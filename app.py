import asyncio
import hashlib
import json
import logging
import os
import pwd
import re
import secrets
import subprocess
import threading
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from fastapi import Cookie, Depends, FastAPI, File, Form, HTTPException, Request, Response, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.concurrency import run_in_threadpool
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel, ConfigDict, Field, model_validator

from accounting import (
    compute_hand_debt_paid_tl,
    compute_summary,
    format_month_label,
    get_asset_rate,
    get_15_to_14_cycle,
    is_shared_visible_expense,
    refresh_closing_snapshots,
    seal_missing_closings,
)
from pdf_parser import (
    MAX_UPLOAD_BYTES,
    UploadLimitExceededError,
    UploadValidationError,
    extract_text_from_image,
    extract_text_from_pdf,
    parse_receipt_or_statement_text,
    validate_uploaded_content,
)
from rules import enforce_bill_and_special_rules, line_total, normalize_iso_date, normalize_merchant_tag
from settings_schema import (
    CONFIG_KEYS,
    export_settings_json,
    parse_settings_json,
    reset_scalar_settings,
    sanitize_settings,
)
from storage import (
    BASE_DIR,
    CLOSINGS_DIR,
    DATA_FILE,
    UPLOADS_DIR,
    InvalidLedgerBackupError,
    InvalidRecoveryPinError,
    LedgerBackupError,
    LedgerCorruptError,
    LedgerRestoreError,
    hash_pin,
    is_legacy_pin_hash,
    ledger_lock,
    list_ledger_backups,
    load_ledger,
    restore_ledger_backup,
    save_ledger,
    verify_pin,
)

app = FastAPI(title="Defterdar v2.0 — Kişisel & Ortak Muhasebe Sistemi")


@app.on_event("startup")
def _seal_closings_on_startup() -> None:
    """Sunucu kapalıyken biten dönemleri ekran açılmasını beklemeden kapat."""
    try:
        with ledger_lock():
            seal_missing_closings(load_ledger())
    except Exception:
        logging.getLogger(__name__).exception("Açılışta eksik dönem kapanışları tamamlanamadı")


@app.exception_handler(LedgerCorruptError)
def ledger_corrupt_error_handler(_request: Request, _exc: LedgerCorruptError):
    return JSONResponse(
        status_code=503,
        content={
            "detail": (
                "Defter dosyası bozuk veya eksik; veriler değiştirilmedi. "
                "Kurtarma seçenekleri için /api/recovery adresini kullanın."
            )
        },
    )


@app.exception_handler(LedgerBackupError)
def ledger_backup_error_handler(_request: Request, _exc: LedgerBackupError):
    return JSONResponse(
        status_code=503,
        content={"detail": "Günlük yedek oluşturulamadı; mevcut defter değiştirilmedi."},
    )


@app.exception_handler(LedgerRestoreError)
def ledger_restore_error_handler(_request: Request, _exc: LedgerRestoreError):
    return JSONResponse(
        status_code=503,
        content={"detail": str(_exc)},
    )


@app.exception_handler(InvalidLedgerBackupError)
def invalid_ledger_backup_error_handler(_request: Request, _exc: InvalidLedgerBackupError):
    return JSONResponse(status_code=400, content={"detail": str(_exc)})


@app.exception_handler(RequestValidationError)
def invalid_request_handler(_request: Request, exc: RequestValidationError):
    """Alan hatasını okunur metin olarak döndür (varsayılan yanıt NaN girdide kendisi çöker)."""
    fields = sorted({".".join(str(p) for p in e.get("loc", ())[1:]) for e in exc.errors()} - {""})
    detail = f"Geçersiz veya eksik bilgi: {', '.join(fields)}." if fields else "Gönderilen bilgi geçersiz."
    return JSONResponse(status_code=422, content={"detail": detail})


app.add_middleware(
    CORSMiddleware,
    allow_origins=["http://localhost:8765", "http://127.0.0.1:8765", "http://100.110.62.3:8765"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# Active in-memory sessions: token -> user_id
ACTIVE_SESSIONS: Dict[str, str] = {}
# token -> bitiş zamanı; çerezin süresi sunucuda da geçerli olsun
SESSION_EXPIRES: Dict[str, float] = {}
SESSION_COOKIE_NAME = "defterdar_session"


def _positive_int_env(name: str, default: int, maximum: int) -> int:
    try:
        value = int(os.getenv(name, str(default)))
    except ValueError:
        value = default
    return max(1, min(maximum, value))


PIN_LOGIN_MAX_ATTEMPTS = _positive_int_env("PIN_LOGIN_MAX_ATTEMPTS", 5, 100)
PIN_LOGIN_LOCKOUT_SECONDS = _positive_int_env("PIN_LOGIN_LOCKOUT_SECONDS", 300, 86400)
_LOGIN_FAILURES: Dict[Tuple[str, str], Tuple[int, float]] = {}
_LOGIN_FAILURES_LOCK = threading.Lock()


def _login_rate_limit_keys(
    client_ip: str,
    user_id: Optional[str],
    fallback_user_ids: Optional[List[str]] = None,
) -> List[Tuple[str, str]]:
    keys = [("ip", client_ip)]
    if user_id:
        keys.append(("user", user_id))
    else:
        keys.extend(("user", uid) for uid in fallback_user_ids or [])
    return keys


def _login_retry_after(keys: List[Tuple[str, str]]) -> int:
    now = time.monotonic()
    with _LOGIN_FAILURES_LOCK:
        retry_after = 0
        for key in keys:
            entry = _LOGIN_FAILURES.get(key)
            if entry is None:
                continue
            failures, locked_until = entry
            if locked_until > now:
                retry_after = max(retry_after, max(1, int(locked_until - now + 0.999)))
            elif locked_until:
                _LOGIN_FAILURES.pop(key, None)
        return retry_after


def _record_login_failure(keys: List[Tuple[str, str]]) -> int:
    now = time.monotonic()
    with _LOGIN_FAILURES_LOCK:
        retry_after = 0
        for key in keys:
            failures, locked_until = _LOGIN_FAILURES.get(key, (0, 0.0))
            failures += 1
            if failures >= PIN_LOGIN_MAX_ATTEMPTS:
                locked_until = now + PIN_LOGIN_LOCKOUT_SECONDS
                retry_after = max(retry_after, PIN_LOGIN_LOCKOUT_SECONDS)
            _LOGIN_FAILURES[key] = (failures, locked_until)
        return retry_after


def _clear_login_failures(keys: List[Tuple[str, str]]) -> None:
    with _LOGIN_FAILURES_LOCK:
        for key in keys:
            _LOGIN_FAILURES.pop(key, None)


def _login_client_ip(request: Request) -> str:
    return request.client.host if request.client else "unknown"


def _session_user_id(token: Optional[str]) -> Optional[str]:
    if token and SESSION_EXPIRES.get(token, float("inf")) <= time.time():
        ACTIVE_SESSIONS.pop(token, None)
        SESSION_EXPIRES.pop(token, None)
    return ACTIVE_SESSIONS.get(token) if token else None


def get_current_user_id(defterdar_session: Optional[str] = Cookie(default=None)) -> str:
    ledger = load_ledger()
    settings = ledger.get("settings", {})
    lock_enabled = settings.get("lock_enabled", True)
    if not lock_enabled:
        return "user_1"
    uid = _session_user_id(defterdar_session)
    if uid is None:
        raise HTTPException(status_code=401, detail="Oturum kilitli. Lütfen PIN kodunuzu girin.")
    user_obj = next((u for u in settings.get("users", []) if u.get("id") == uid), None)
    if user_obj is not None and user_obj.get("enabled", True) is False:
        ACTIVE_SESSIONS.pop(defterdar_session, None)
        raise HTTPException(status_code=401, detail="Kullanıcı hesabı devre dışı bırakılmış.")
    return uid


# Yanıtı ağda kaybolan bir kaydı istemci aynı kimlikle yineleyince ikinci kayıt oluşmasın.
REPLAY_TTL_SECONDS = 900.0
REPLAY_MAX_ENTRIES = 100
_REQUEST_ID_RE = re.compile(r"[A-Za-z0-9-]{8,64}")


class _Replay:
    def __init__(self) -> None:
        self.lock = asyncio.Lock()
        self.created = time.monotonic()
        self.reply: Optional[Tuple[int, bytes, Dict[str, str]]] = None


_REPLAYS: Dict[Tuple[str, str, str, str], _Replay] = {}


def _replay_entry(key: Tuple[str, str, str, str]) -> _Replay:
    oldest_allowed = time.monotonic() - REPLAY_TTL_SECONDS
    for old in [k for k, v in _REPLAYS.items() if v.created < oldest_allowed]:
        _REPLAYS.pop(old, None)
    while len(_REPLAYS) >= REPLAY_MAX_ENTRIES and key not in _REPLAYS:
        _REPLAYS.pop(next(iter(_REPLAYS)))
    return _REPLAYS.setdefault(key, _Replay())


@app.middleware("http")
async def replay_repeated_request(request: Request, call_next):
    request_id = request.headers.get("x-request-id", "")
    path = request.url.path
    if (
        request.method not in ("POST", "PUT")
        or not _REQUEST_ID_RE.fullmatch(request_id)
        or path.startswith(("/api/auth/", "/api/recovery"))
    ):
        return await call_next(request)
    try:
        user_id = await run_in_threadpool(get_current_user_id, request.cookies.get(SESSION_COOKIE_NAME))
    except (HTTPException, LedgerCorruptError):
        return await call_next(request)  # hatayı ucun kendisi üretsin

    entry = _replay_entry((user_id, request.method, path, request_id))
    async with entry.lock:  # ilk istek sürerken gelen yineleme sonucu bekler
        if entry.reply is None:
            response = await call_next(request)
            body = b"".join([chunk async for chunk in response.body_iterator])
            reply = (response.status_code, body, dict(response.headers))
            if 200 <= response.status_code < 300:
                entry.reply = reply
        else:
            reply = entry.reply
    return Response(content=reply[1], status_code=reply[0], headers=reply[2])


def _require_user_1(user_id: str, detail: str = "Bu işlem için yalnızca 1. Kullanıcı yetkilidir.") -> None:
    if user_id != "user_1":
        raise HTTPException(status_code=403, detail=detail)


def _revoke_user_sessions(target_user_id: str, keep: Optional[str] = None) -> None:
    for tok in [t for t, uid in ACTIVE_SESSIONS.items() if uid == target_user_id and t != keep]:
        ACTIVE_SESSIONS.pop(tok, None)


def _validate_user2_new_expense(
    *,
    expense_scope: str,
    paid_by: Optional[str],
    is_tas_ocagi: bool,
    card_id: Optional[str],
    image_filename: Optional[str],
    receipt_id: Optional[str],
    ledger: Dict[str, Any],
    user_id: str,
) -> None:
    if expense_scope != "ortak":
        raise HTTPException(status_code=403, detail="2. Kullanıcı yalnızca Ortak harcama ekleyebilir.")
    if is_tas_ocagi:
        raise HTTPException(status_code=403, detail="2. Kullanıcı Taş Ocağı kaydı ekleyemez.")
    if paid_by is not None and paid_by.strip() and paid_by != user_id:
        raise HTTPException(status_code=403, detail="2. Kullanıcı başka kullanıcı adına harcama ekleyemez.")
    if card_id is not None and card_id.strip():
        raise HTTPException(status_code=403, detail="2. Kullanıcı kredi kartı bağlayamaz.")
    if image_filename is not None and image_filename.strip():
        if not Path(image_filename).name.startswith("u2_"):
            raise HTTPException(status_code=403, detail="Bu fiş görselini kullanma yetkiniz yok.")
    if receipt_id is not None and receipt_id.strip():
        rec = next((r for r in ledger.get("receipts", []) if r.get("id") == receipt_id), None)
        if rec is None or rec.get("paid_by") != user_id:
            raise HTTPException(status_code=403, detail="Başka kullanıcının fişine kalem eklenemez.")


def _require_iso_date(value: Optional[str], field: str = "date") -> str:
    """Tarihi doğrular ve tek biçime (YYYY-AA-GG) çevirip döndürür.

    "2026-12-5" -> "2026-12-05"; "2026-12-14T10:00:00" -> "2026-12-14". Diğer biçimler 422.
    """
    fixed = normalize_iso_date(value)
    if fixed is None:
        raise HTTPException(status_code=422, detail=f"Geçersiz tarih ({field}): YYYY-AA-GG olmalı.")
    return fixed


def _require_valid_paid_by(ledger: Dict[str, Any], value: Optional[str], field: str = "paid_by") -> None:
    """"Kim ödedi" boş bırakılabilir (varsayılan atanır); doluysa tanımlı kullanıcılardan biri olmalı."""
    if value is None or not str(value).strip():
        return
    valid = {u.get("id") for u in ledger.get("settings", {}).get("users", []) if isinstance(u, dict)}
    if value not in valid:
        raise HTTPException(
            status_code=422,
            detail=f"Geçersiz '{field}': tanımlı kullanıcılardan biri olmalı ({', '.join(sorted(v for v in valid if v))}).",
        )


def _require_reasonable_receipt_date(value: Optional[str], field: str = "date") -> str:
    value = _require_iso_date(value, field)
    dt = datetime.strptime(value, "%Y-%m-%d").date()
    today = datetime.now().date()
    if dt > today + timedelta(days=1) or dt.year < 2000:
        raise HTTPException(
            status_code=422,
            detail=f"Geçersiz fiş tarihi ({field}): gelecekteki veya mantıksız yıl ({dt.year}) kaydedilemez.",
        )
    return value


def _require_total(quantity: float, unit_price: float, total: Optional[float] = None) -> float:
    """Satır toplamı: verilmişse kuruşa yuvarlanır, yoksa miktar × birim fiyat."""
    value = line_total(1, total) if total is not None else line_total(quantity, unit_price)
    if abs(value) > MAX_AMOUNT:
        raise HTTPException(status_code=422, detail="Tutar çok büyük.")
    return value


def _reseal_closings(ledger: Dict[str, Any], dates: List[str]) -> None:
    """Etkilenen arşivlenmiş dönem kapanışlarını yeniden mühürle.

    Ana kayıt zaten kaydedildiği için burada çıkan hata isteği başarısız saymamalı;
    sadece loglanır (arşiv bir sonraki düzenlemede yeniden hesaplanır).
    """
    try:
        refresh_closing_snapshots(ledger, dates)
    except Exception:
        logging.getLogger(__name__).exception("Kapanış arşivi yeniden mühürlenemedi")


def _reseal_if_opening_changed(ledger: Dict[str, Any], old_opening: Any) -> None:
    """Açılış bakiyesi bütün dönemlerin devredenini değiştirir."""
    if ledger["settings"].get("opening_balance") != old_opening:
        _reseal_closings(ledger, ["0001-01-01"])


def _remove_by_id(ledger: Dict[str, Any], key: str, item_id: str, not_found: str) -> Dict[str, Any]:
    items = ledger.get(key, [])
    target = next((x for x in items if x.get("id") == item_id), None)
    if target is None:
        raise HTTPException(status_code=404, detail=not_found)
    ledger[key] = [x for x in items if x is not target]
    return target


def _sync_receipt(ledger: Dict[str, Any], receipt_id: str) -> None:
    """Fiş başlığını kalemlerle eşitle; kalemi kalmayan fişi sil (öksüz kalmasın)."""
    if not receipt_id:
        return
    items = [e for e in ledger.get("expenses", []) if e.get("receipt_id") == receipt_id]
    if not items:
        ledger["receipts"] = [r for r in ledger.get("receipts", []) if r.get("id") != receipt_id]
        return
    for r in ledger.get("receipts", []):
        if r.get("id") == receipt_id:
            r["item_count"] = len(items)
            r["total_amount"] = round(sum(float(e.get("total_price") or 0) for e in items), 2)


def _update_by_id(ledger: Dict[str, Any], key: str, item_id: str, payload: BaseModel, not_found: str,
                  date_fields: tuple = ("date",)) -> Dict[str, Any]:
    """Gönderilen (None olmayan) alanları kayda yazar; tarih alanları ISO olmalı."""
    changes = payload.model_dump(exclude_none=True)
    for f in date_fields:
        # Yalnızca vade tarihi boşaltılabilir; tarihi silinen kayıt hiçbir döneme girmez.
        if changes.get(f) or (f in changes and f != "due_date"):
            changes[f] = _require_iso_date(changes[f], f)
    target = next((x for x in ledger.get(key, []) if x.get("id") == item_id), None)
    if target is None:
        raise HTTPException(status_code=404, detail=not_found)
    for k, v in changes.items():
        # Borç miktarı gram/adet olabilir; diğer tutarlar kuruşa yuvarlanır.
        target[k] = round(v, 4 if k == "borrowed_amount" else 2) if isinstance(v, float) else v
    return target


# --- Pydantic Schemas ---

# Kuruşun float'ta kesin kaldığı ve toplamların taşmadığı üst sınır (1 trilyon).
MAX_AMOUNT = 1_000_000_000_000.0


class ApiInput(BaseModel):
    """İstek gövdelerinin tabanı: NaN/Infinity ve mantıksız büyük sayılar deftere giremez."""

    model_config = ConfigDict(allow_inf_nan=False)

    @model_validator(mode="after")
    def _limit_numbers(self):
        for name in type(self).model_fields:
            value = getattr(self, name)
            for number in value.values() if isinstance(value, dict) else (value,):
                if isinstance(number, float) and abs(number) > MAX_AMOUNT:
                    raise ValueError(f"{name}: tutar çok büyük")
        return self


class PinLoginInput(ApiInput):
    pin: str = Field(max_length=128)
    user_id: Optional[str] = None


class SecuritySettingsUpdate(ApiInput):
    app_name: Optional[str] = None
    currency: Optional[str] = None
    opening_balance: Optional[float] = None
    monthly_aidat_amount: Optional[float] = None
    privacy_mode_default: Optional[bool] = None
    auto_lock_minutes: Optional[int] = None
    lock_enabled: Optional[bool] = None
    cycle_start_day: Optional[int] = None
    auto_daily_backup: Optional[bool] = None
    auto_closing_snapshot: Optional[bool] = None
    show_morning_closing_banner: Optional[bool] = None
    enforce_special_rules: Optional[bool] = None
    default_expense_scope: Optional[str] = None
    default_payment_method: Optional[str] = None
    session_max_age_days: Optional[int] = None
    ocr_auto_crop: Optional[bool] = None
    ocr_auto_rotate: Optional[bool] = None
    ocr_target_short_edge: Optional[int] = None
    default_chart_range: Optional[str] = None
    toast_duration_ms: Optional[int] = None
    confirm_before_delete: Optional[bool] = None
    user_1_name: Optional[str] = None
    user_1_new_pin: Optional[str] = None
    user_2_enabled: Optional[bool] = None
    user_2_name: Optional[str] = None
    user_2_new_pin: Optional[str] = None


class SettingsImportInput(ApiInput):
    raw_json: str


class LedgerRecoveryInput(ApiInput):
    backup_name: str = Field(max_length=100)
    pin: str = Field(max_length=128)


class ExpenseItemCreate(ApiInput):
    date: str
    merchant: str
    item_name: str = Field(min_length=1)
    category: str = Field(min_length=1)
    quantity: float = Field(default=1.0, gt=0)
    unit_price: float  # negatif olabilir: fiş indirim satırı
    total_price: Optional[float] = None
    payment_method: str = "Kredi Kartı"
    expense_scope: str = "ortak"
    paid_by: Optional[str] = None
    is_tas_ocagi: bool = False
    is_bag: bool = False
    notes: str = ""
    receipt_id: Optional[str] = None
    image_filename: Optional[str] = None
    card_id: Optional[str] = None
    client_request_id: Optional[str] = Field(default=None, min_length=1, max_length=128)


class ExpenseItemUpdate(ApiInput):
    card_id: Optional[str] = None
    date: Optional[str] = None
    merchant: Optional[str] = None
    item_name: Optional[str] = None
    category: Optional[str] = None
    quantity: Optional[float] = None
    unit_price: Optional[float] = None
    total_price: Optional[float] = None
    payment_method: Optional[str] = None
    expense_scope: Optional[str] = None
    paid_by: Optional[str] = None
    is_tas_ocagi: Optional[bool] = None
    notes: Optional[str] = None


class BulkReceiptItemCreate(ApiInput):
    date: Optional[str] = None
    merchant: Optional[str] = None
    item_name: str = Field(min_length=1)
    category: str = "Diğer"
    quantity: float = Field(default=1.0, gt=0)
    unit_price: float
    total_price: Optional[float] = None
    payment_method: Optional[str] = None
    expense_scope: str = "ortak"
    paid_by: Optional[str] = None
    is_tas_ocagi: bool = False
    is_bag: bool = False
    notes: str = ""


class BulkReceiptCreate(ApiInput):
    date: str
    merchant: str
    source_type: str = "Market Fişi"
    payment_method: str = "Kredi Kartı"
    paid_by: Optional[str] = None
    image_filename: Optional[str] = None
    notes: str = ""
    items: List[BulkReceiptItemCreate]


class IncomeCreate(ApiInput):
    date: str
    title: str
    category: str = "Maaş (Net)"
    amount: float = Field(gt=0)
    gross_earned: Optional[float] = None
    payroll_deduction: Optional[float] = None
    notes: str = ""


class PayrollWithBankDeductionCreate(ApiInput):
    date: str
    title: str = "Aylık Maaş"
    gross_earned: float = 0.0
    payroll_deduction: float = 0.0
    net_received: float = Field(gt=0)
    kmh_bank_deduction: float = Field(default=0.0, ge=0)
    bank_name: str = "Maaş Bankası"
    kmh_category: str = "Ek Hesap (KMH) Kesintisi / Faizi"
    notes: str = ""


class BankDeductionCreate(ApiInput):
    date: str
    title: str
    category: str = "Banka Kesintisi / Masraf"
    bank_name: str = ""
    amount: float = Field(gt=0)
    notes: str = ""


class CreditCardCreate(ApiInput):
    card_name: str
    bank_name: str
    statement_debt: float = Field(ge=0)
    min_payment: float = Field(default=0.0, ge=0)
    due_date: str = ""
    paid_amount: float = Field(default=0.0, ge=0)
    notes: str = ""


class DebtPaymentInput(ApiInput):
    amount: float = Field(gt=0)
    date: Optional[str] = None
    notes: str = ""
    tl_amount: Optional[float] = Field(default=None, ge=0)


class HandDebtCreate(ApiInput):
    subtab: str = "Altın Borcu"
    creditor: str
    asset_type: str = "gram_24"
    asset_label: str = "24 Ayar Gram Altın"
    borrowed_amount: float = Field(gt=0)
    paid_amount: float = Field(default=0.0, ge=0)
    borrow_date: str
    due_date: str = ""
    notes: str = ""


class IncomeUpdate(ApiInput):
    date: Optional[str] = None
    title: Optional[str] = None
    category: Optional[str] = None
    amount: Optional[float] = Field(default=None, gt=0)
    notes: Optional[str] = None


class BankDeductionUpdate(ApiInput):
    date: Optional[str] = None
    title: Optional[str] = None
    category: Optional[str] = None
    bank_name: Optional[str] = None
    amount: Optional[float] = Field(default=None, gt=0)
    notes: Optional[str] = None


class CreditCardUpdate(ApiInput):
    card_name: Optional[str] = None
    bank_name: Optional[str] = None
    statement_debt: Optional[float] = Field(default=None, ge=0)
    min_payment: Optional[float] = Field(default=None, ge=0)
    due_date: Optional[str] = None
    notes: Optional[str] = None
    # True ise girilen tutar yeni bir ekstredir: önceki ekstrenin ödemeleri arşive taşınır.
    # Varsayılan False: tutar yalnızca düzeltilir, ödemeler kartta kalır.
    new_statement: bool = False


class HandDebtUpdate(ApiInput):
    creditor: Optional[str] = None
    borrowed_amount: Optional[float] = Field(default=None, gt=0)
    borrow_date: Optional[str] = None
    due_date: Optional[str] = None
    notes: Optional[str] = None


class AidatUpdate(ApiInput):
    amount: Optional[float] = Field(default=None, gt=0)
    notes: Optional[str] = None


class BudgetsUpdate(ApiInput):
    budgets: Dict[str, float]


class RecurringCreate(ApiInput):
    kind: str = Field(pattern="^(expense|income|deduction)$")
    title: str = Field(min_length=1)
    amount: float = Field(gt=0)
    category: str = ""
    merchant: str = ""
    payment_method: str = "Kredi Kartı"
    expense_scope: str = "ortak"
    card_id: str = ""
    bank_name: str = ""
    notes: str = ""
    mark_applied_date: Optional[str] = None  # formdan kaydedilip aynı anda tekrarlayan yapıldıysa bu dönemi "eklendi" say


class RecurringApply(ApiInput):
    date: Optional[str] = None
    amount: Optional[float] = Field(default=None, gt=0)


class GoldPricesUpdate(ApiInput):
    gram_24: float
    gram_22: float
    ceyrek: float
    yarim: float
    tam: float
    cumhuriyet: float
    usd: float
    eur: float


class CategoryAddInput(ApiInput):
    group: str
    name: str
    parent_tab: Optional[str] = None


class CategoryReorderInput(ApiInput):
    group: str
    categories: List[str]


class CustomEntryCreate(ApiInput):
    tab_name: str
    subtab_name: str = "Genel"
    date: str
    title: str
    amount: float
    unit: str = "TRY"
    notes: str = ""


class AidatCreate(ApiInput):
    month_key: str = Field(pattern=r"^\d{4}-(0[1-9]|1[0-2])$")
    amount: float = Field(default=500.0, gt=0)
    status: str = Field(default="unpaid", pattern="^(paid|unpaid)$")
    paid_date: str = ""
    notes: str = ""


class SettlementCreate(ApiInput):
    cycle_start: str
    amount: float
    from_user: str = "user_2"
    to_user: str = "user_1"
    date: Optional[str] = None
    notes: str = ""


# --- Auth Endpoints ---

@app.get("/api/auth/status")
def auth_status(defterdar_session: Optional[str] = Cookie(default=None)):
    ledger = load_ledger()
    settings = ledger.get("settings", {})
    lock_enabled = settings.get("lock_enabled", True)
    users = settings.get("users", [])
    public_users = [
        {"id": u["id"], "name": u["name"], "role": u["role"], "enabled": u.get("enabled", True)}
        for u in users
    ]

    extra_ui = {
        "privacy_mode_default": settings.get("privacy_mode_default", False),
        "auto_lock_minutes": settings.get("auto_lock_minutes", 3),
        "lock_enabled": lock_enabled,
        "toast_duration_ms": settings.get("toast_duration_ms", 3800),
        "default_chart_range": settings.get("default_chart_range", "daily"),
        "confirm_before_delete": settings.get("confirm_before_delete", True),
        "currency": settings.get("currency", "TRY"),
    }

    if not lock_enabled:
        return {
            "authenticated": True,
            "user_id": "user_1",
            "users": public_users,
            **extra_ui,
        }

    uid = _session_user_id(defterdar_session)
    return {
        "authenticated": bool(uid),
        "user_id": uid,
        "users": public_users,
        **extra_ui,
    }


@app.post("/api/auth/login")
def auth_login(
    payload: PinLoginInput,
    response: Response,
    client_ip: str = Depends(_login_client_ip),
):
    if not isinstance(client_ip, str):
        client_ip = "unknown"
    ledger = load_ledger()
    users = ledger.get("settings", {}).get("users", [])
    fallback_user_ids = [
        user["id"] for user in users
        if user.get("enabled", True) is not False and user.get("id")
    ]
    limit_keys = _login_rate_limit_keys(client_ip, payload.user_id, fallback_user_ids)
    retry_after = _login_retry_after(limit_keys)
    if retry_after:
        raise HTTPException(
            status_code=429,
            detail="Çok fazla hatalı PIN denemesi. Lütfen daha sonra tekrar deneyin.",
            headers={"Retry-After": str(retry_after)},
        )

    matched_user = None
    for u in users:
        if u.get("enabled", True) is False:
            continue
        if payload.user_id and u["id"] != payload.user_id:
            continue
        if verify_pin(payload.pin, u.get("pin_hash", "")):
            matched_user = u
            break

    if not matched_user:
        retry_after = _record_login_failure(limit_keys)
        if retry_after:
            raise HTTPException(
                status_code=429,
                detail="Çok fazla hatalı PIN denemesi. Lütfen daha sonra tekrar deneyin.",
                headers={"Retry-After": str(retry_after)},
            )
        raise HTTPException(status_code=401, detail="Hatalı PIN kodu! Lütfen tekrar deneyin.")

    _clear_login_failures(
        _login_rate_limit_keys(client_ip, matched_user["id"])
    )

    if is_legacy_pin_hash(matched_user.get("pin_hash")):
        old_hash = matched_user["pin_hash"]
        with ledger_lock():
            current_ledger = load_ledger()
            current_user = next(
                (u for u in current_ledger.get("settings", {}).get("users", [])
                 if u.get("id") == matched_user["id"]),
                None,
            )
            if current_user and current_user.get("pin_hash") == old_hash:
                current_user["pin_hash"] = hash_pin(payload.pin)
                save_ledger(current_ledger)

    token = secrets.token_urlsafe(32)
    ACTIVE_SESSIONS[token] = matched_user["id"]
    max_age_days = int(ledger.get("settings", {}).get("session_max_age_days", 7) or 7)
    max_age = 60 * 60 * 24 * max(1, min(30, max_age_days))
    for old in [t for t in SESSION_EXPIRES if t not in ACTIVE_SESSIONS]:
        SESSION_EXPIRES.pop(old, None)
    SESSION_EXPIRES[token] = time.time() + max_age
    response.set_cookie(
        key=SESSION_COOKIE_NAME,
        value=token,
        httponly=True,
        samesite="lax",
        max_age=max_age,
    )
    return {"status": "ok", "user_id": matched_user["id"], "name": matched_user["name"]}


@app.get("/api/recovery")
def ledger_recovery_status():
    try:
        load_ledger()
    except LedgerCorruptError:
        return {
            "status": "recovery_required",
            "backups": list_ledger_backups(),
        }
    return {"status": "ok", "backups": []}


@app.post("/api/recovery/restore")
def restore_ledger_endpoint(
    payload: LedgerRecoveryInput,
    client_ip: str = Depends(_login_client_ip),
):
    recovery_keys = [("recovery_ip", client_ip), ("recovery_user", "user_1")]
    retry_after = _login_retry_after(recovery_keys)
    if retry_after:
        raise HTTPException(
            status_code=429,
            detail="Çok fazla hatalı PIN denemesi. Lütfen daha sonra tekrar deneyin.",
            headers={"Retry-After": str(retry_after)},
        )

    try:
        load_ledger()
    except LedgerCorruptError:
        pass
    else:
        raise HTTPException(status_code=409, detail="Defter geçerli; geri yükleme yapılmadı.")

    try:
        restore_ledger_backup(payload.backup_name, payload.pin)
    except InvalidRecoveryPinError:
        retry_after = _record_login_failure(recovery_keys)
        if retry_after:
            raise HTTPException(
                status_code=429,
                detail="Çok fazla hatalı PIN denemesi. Lütfen daha sonra tekrar deneyin.",
                headers={"Retry-After": str(retry_after)},
            )
        raise HTTPException(status_code=401, detail="Yedek için hatalı PIN.")

    _clear_login_failures(recovery_keys)
    ACTIVE_SESSIONS.clear()
    return {
        "status": "ok",
        "message": "Yedek doğrulandı ve geri yüklendi. Lütfen yeniden giriş yapın.",
    }


@app.post("/api/auth/logout")
def auth_logout(response: Response, defterdar_session: Optional[str] = Cookie(default=None)):
    if defterdar_session and defterdar_session in ACTIVE_SESSIONS:
        ACTIVE_SESSIONS.pop(defterdar_session, None)
    response.delete_cookie(SESSION_COOKIE_NAME)
    return {"status": "ok"}


@app.put("/api/auth/settings")
def update_security_settings(
    payload: SecuritySettingsUpdate,
    user_id: str = Depends(get_current_user_id),
    defterdar_session: Optional[str] = Cookie(default=None),
):
    if user_id != "user_1":
        raise HTTPException(status_code=403, detail="Ayarları sadece 1. Kullanıcı değiştirebilir.")
    for new_pin in (payload.user_1_new_pin, payload.user_2_new_pin):
        if new_pin and len(new_pin.strip()) < 4:
            raise HTTPException(status_code=422, detail="PIN en az 4 haneli olmalı.")
    with ledger_lock():
        ledger = load_ledger()
        settings = ledger["settings"]
        old_opening = settings.get("opening_balance")

        updates = {k: getattr(payload, k) for k in CONFIG_KEYS if getattr(payload, k, None) is not None}
        settings = sanitize_settings(updates, settings)
        ledger["settings"] = settings

        users = settings.get("users", [])
        for u in users:
            if u["id"] == "user_1":
                if (payload.user_1_name or "").strip():
                    u["name"] = payload.user_1_name.strip()
                if payload.user_1_new_pin:
                    u["pin_hash"] = hash_pin(payload.user_1_new_pin)
                    _revoke_user_sessions("user_1", keep=defterdar_session)  # bu cihaz açık kalır
            elif u["id"] == "user_2":
                if payload.user_2_enabled is not None:
                    u["enabled"] = payload.user_2_enabled
                    if payload.user_2_enabled is False:
                        _revoke_user_sessions("user_2")
                if (payload.user_2_name or "").strip():
                    u["name"] = payload.user_2_name.strip()
                if payload.user_2_new_pin:
                    u["pin_hash"] = hash_pin(payload.user_2_new_pin)
                    _revoke_user_sessions("user_2")

        save_ledger(ledger)
        _reseal_if_opening_changed(ledger, old_opening)
        safe_ledger, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "ledger": safe_ledger, "summary": summary}


@app.get("/api/settings")
def get_settings(user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Ayarları yalnızca 1. Kullanıcı görüntüleyebilir.")
    ledger = load_ledger()
    st = sanitize_settings({}, ledger.get("settings", {}))
    return {"status": "ok", "settings": {k: st[k] for k in CONFIG_KEYS}}


@app.post("/api/settings/reset")
def reset_settings_endpoint(user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Ayarları sadece 1. Kullanıcı sıfırlayabilir.")
    with ledger_lock():
        ledger = load_ledger()
        old_opening = ledger["settings"].get("opening_balance")
        ledger["settings"] = reset_scalar_settings(ledger.get("settings", {}))
        save_ledger(ledger)
        _reseal_if_opening_changed(ledger, old_opening)
        safe_ledger, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "ledger": safe_ledger, "summary": summary}


@app.get("/api/settings/export")
def export_settings_endpoint(user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Ayarları yalnızca 1. Kullanıcı dışa aktarabilir.")
    ledger = load_ledger()
    raw = export_settings_json(ledger.get("settings", {}))
    return Response(
        content=raw,
        media_type="application/json",
        headers={"Content-Disposition": 'attachment; filename="defterdar-ayarlar.json"'},
    )


@app.post("/api/settings/import")
def import_settings_endpoint(payload: SettingsImportInput, user_id: str = Depends(get_current_user_id)):
    if user_id != "user_1":
        raise HTTPException(status_code=403, detail="Ayarları sadece 1. Kullanıcı içe aktarabilir.")
    with ledger_lock():
        ledger = load_ledger()
        updated, err = parse_settings_json(payload.raw_json, ledger.get("settings", {}))
        if err or updated is None:
            raise HTTPException(status_code=400, detail=err or "Geçersiz ayar dosyası.")
        old_opening = ledger["settings"].get("opening_balance")
        ledger["settings"] = updated
        save_ledger(ledger)
        _reseal_if_opening_changed(ledger, old_opening)
        safe_ledger, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "ledger": safe_ledger, "summary": summary}


# --- Core Ledger & Protected Uploads ---

@app.get("/api/ledger")
def get_ledger(cycle_start: Optional[str] = None, user_id: str = Depends(get_current_user_id)):
    with ledger_lock():
        ledger = load_ledger()
        safe_ledger, summary = compute_summary(ledger, selected_cycle_start=cycle_start, viewer_user_id=user_id)
    return {"ledger": safe_ledger, "summary": summary}


@app.get("/api/uploads/{filename}")
def get_receipt_image(filename: str, user_id: str = Depends(get_current_user_id)):
    clean_name = Path(filename).name
    if user_id != "user_1":
        ledger = load_ledger()
        allowed = clean_name.startswith("u2_") or any(
            Path(e.get("image_filename") or "").name == clean_name and is_shared_visible_expense(e)
            for e in ledger.get("expenses", [])
        )
        if not allowed:
            raise HTTPException(status_code=403, detail="Bu dosyaya erişim yetkiniz yok.")
    target = UPLOADS_DIR / clean_name
    if not target.exists() or not target.is_file():
        raise HTTPException(status_code=404, detail="Fiş görseli bulunamadı.")
    return FileResponse(str(target))


# --- Expenses (Add, Edit, Delete, Toggle) ---

@app.post("/api/expenses")
def add_expense(item: ExpenseItemCreate, user_id: str = Depends(get_current_user_id)):
    item.date = _require_iso_date(item.date)
    with ledger_lock():
        ledger = load_ledger()
        _require_valid_paid_by(ledger, item.paid_by)
        if user_id != "user_1":
            _validate_user2_new_expense(
                expense_scope=item.expense_scope,
                paid_by=item.paid_by,
                is_tas_ocagi=item.is_tas_ocagi,
                card_id=item.card_id,
                image_filename=item.image_filename,
                receipt_id=item.receipt_id,
                ledger=ledger,
                user_id=user_id,
            )
        if item.client_request_id:
            existing = next(
                (entry for entry in ledger.get("expenses", [])
                 if entry.get("client_request_id") == item.client_request_id),
                None,
            )
            if existing is not None:
                if user_id != "user_1" and (
                    existing.get("paid_by") != user_id or not is_shared_visible_expense(existing)
                ):
                    raise HTTPException(status_code=403, detail="Bu istek kimliği başka bir kullanıcıya ait.")
                _, summary = compute_summary(ledger, viewer_user_id=user_id)
                return {"status": "ok", "item": existing, "summary": summary}
        total_p = _require_total(item.quantity, item.unit_price, item.total_price)
        new_item = {
            "id": f"exp_{uuid.uuid4().hex[:8]}",
            "receipt_id": item.receipt_id or "",
            "date": item.date,
            "merchant": item.merchant,
            "merchant_tag": normalize_merchant_tag(item.merchant),
            "item_name": item.item_name,
            "category": item.category,
            "quantity": item.quantity,
            "unit_price": round(item.unit_price, 2),
            "total_price": total_p,
            "payment_method": item.payment_method,
            "expense_scope": "ortak" if user_id != "user_1" else item.expense_scope,
            "paid_by": user_id if user_id != "user_1" else (item.paid_by or user_id),
            "is_tas_ocagi": False if user_id != "user_1" else item.is_tas_ocagi,
            "is_bag": item.is_bag,
            "image_filename": item.image_filename or "",
            "notes": item.notes,
            "card_id": "" if user_id != "user_1" else (item.card_id or ""),
            "created_at": datetime.now().isoformat(),
        }
        if item.client_request_id:
            new_item["client_request_id"] = item.client_request_id
        if bool(ledger.get("settings", {}).get("enforce_special_rules", True)):
            enforce_bill_and_special_rules(new_item)
        if user_id != "user_1" and not is_shared_visible_expense(new_item):
            raise HTTPException(
                status_code=403,
                detail="2. Kullanıcı yalnızca Ortak harcama ekleyebilir; şahsi, Vodafone veya Taş Ocağı kaydı ekleyemez.",
            )
        ledger["expenses"].insert(0, new_item)
        _sync_receipt(ledger, new_item["receipt_id"])
        save_ledger(ledger)
        _reseal_closings(ledger, [new_item["date"]])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
        return {"status": "ok", "item": new_item, "summary": summary}


@app.put("/api/expenses/{item_id}")
def update_expense(item_id: str, payload: ExpenseItemUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Harcama düzenleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    if payload.date is not None:
        payload.date = _require_iso_date(payload.date)
    if payload.quantity is not None and payload.quantity <= 0:
        raise HTTPException(status_code=422, detail="Miktar sıfırdan büyük olmalı.")
    with ledger_lock():
        ledger = load_ledger()
        _require_valid_paid_by(ledger, payload.paid_by)
        for e in ledger.get("expenses", []):
            if e.get("id") == item_id:
                original_date = e.get("date", "")
                enforce_rules = bool(ledger.get("settings", {}).get("enforce_special_rules", True))
                # Kullanıcının ekranda gördüğü kategori (okuma sırasında kurallar uygulanır)
                shown_category = (enforce_bill_and_special_rules(dict(e)) if enforce_rules else e).get("category")

                if payload.date is not None:
                    e["date"] = payload.date
                if payload.merchant is not None:
                    e["merchant"] = payload.merchant
                    e["merchant_tag"] = normalize_merchant_tag(payload.merchant)
                if payload.item_name is not None:
                    e["item_name"] = payload.item_name
                if payload.category is not None:
                    e["category"] = payload.category
                if payload.quantity is not None:
                    e["quantity"] = payload.quantity
                if payload.unit_price is not None:
                    e["unit_price"] = round(payload.unit_price, 2)
                if payload.total_price is not None:
                    e["total_price"] = line_total(1, payload.total_price)
                    if payload.unit_price is None:  # birim fiyat eski tutarda kalmasın
                        e["unit_price"] = round(payload.total_price / float(e.get("quantity") or 1), 2)
                elif payload.quantity is not None or payload.unit_price is not None:
                    e["total_price"] = _require_total(float(e.get("quantity") or 1), float(e.get("unit_price") or 0))
                if payload.payment_method is not None:
                    e["payment_method"] = payload.payment_method
                if payload.expense_scope is not None:
                    e["expense_scope"] = payload.expense_scope
                if payload.paid_by is not None:
                    e["paid_by"] = payload.paid_by
                if payload.is_tas_ocagi is not None:
                    e["is_tas_ocagi"] = payload.is_tas_ocagi
                if payload.notes is not None:
                    e["notes"] = payload.notes
                if payload.card_id is not None:
                    e["card_id"] = payload.card_id

                if payload.category and payload.category != shown_category:
                    e["category_by_user"] = True
                    e["is_tas_ocagi"] = payload.category == "Taş Ocağı Yemek Parası"
                    e["is_bag"] = payload.category == "Poşet & Ambalaj"
                    e["lock_scope"] = False  # kurallar açıksa aşağıda yeniden hesaplanır
                elif payload.is_tas_ocagi:
                    e.pop("category_by_user", None)

                if enforce_rules:
                    enforce_bill_and_special_rules(e)
                _sync_receipt(ledger, e.get("receipt_id", ""))
                for a in ledger.get("aidat_ledger", []):
                    if a.get("expense_id") == item_id:  # ödenmiş aidat, harcama kaydıyla aynı kalsın
                        a.update(amount=e.get("total_price", 0), paid_date=e.get("date", ""))
                save_ledger(ledger)
                _reseal_closings(ledger, [original_date, e.get("date", "")])
                _, summary = compute_summary(ledger, viewer_user_id=user_id)
                return {"status": "ok", "item": e, "summary": summary}
        raise HTTPException(status_code=404, detail="Harcama kalemi bulunamadı.")


@app.post("/api/expenses/{item_id}/toggle-scope")
def toggle_expense_scope(item_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Harcama kapsamını yalnızca 1. Kullanıcı değiştirebilir.")
    with ledger_lock():
        ledger = load_ledger()
        for e in ledger.get("expenses", []):
            if e.get("id") == item_id:
                if bool(ledger.get("settings", {}).get("enforce_special_rules", True)):
                    enforce_bill_and_special_rules(e)
                    if e.get("lock_scope"):
                        raise HTTPException(
                            status_code=400,
                            detail="Ev faturaları/aidat otomatik 'Ortak', Vodafone ve Taş Ocağı otomatik 'Şahsi' olarak sabittir."
                        )
                e["expense_scope"] = "sahsi" if e.get("expense_scope", "ortak") == "ortak" else "ortak"
                save_ledger(ledger)
                _reseal_closings(ledger, [e.get("date", "")])
                _, summary = compute_summary(ledger, viewer_user_id=user_id)
                return {"status": "ok", "item": e, "summary": summary}
        raise HTTPException(status_code=404, detail="Harcama kalemi bulunamadı.")


@app.delete("/api/expenses/{item_id}")
def delete_expense(item_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Harcama silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        removed = _remove_by_id(ledger, "expenses", item_id, "Harcama kalemi bulunamadı.")
        _sync_receipt(ledger, removed.get("receipt_id", ""))
        for a in ledger.get("aidat_ledger", []):
            if a.get("expense_id") == item_id:  # aidat ödemesi silindi -> aidat yeniden ödenmemiş
                a.update(status="unpaid", paid_date="", expense_id="")
        save_ledger(ledger)
        _reseal_closings(ledger, [removed.get("date", "")])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


@app.post("/api/receipts/bulk")
def add_bulk_receipt(payload: BulkReceiptCreate, user_id: str = Depends(get_current_user_id)):
    payload.date = _require_reasonable_receipt_date(payload.date, "date")
    if not payload.items:
        raise HTTPException(status_code=422, detail="Fişte en az bir kalem olmalı.")
    with ledger_lock():
        ledger = load_ledger()
        _require_valid_paid_by(ledger, payload.paid_by)
        for _it in payload.items:
            _require_valid_paid_by(ledger, _it.paid_by, "item.paid_by")
        if user_id != "user_1":
            if payload.paid_by is not None and payload.paid_by.strip() and payload.paid_by != user_id:
                raise HTTPException(status_code=403, detail="2. Kullanıcı başka kullanıcı adına fiş ekleyemez.")
            if payload.image_filename is not None and payload.image_filename.strip():
                if not Path(payload.image_filename).name.startswith("u2_"):
                    raise HTTPException(status_code=403, detail="Bu fiş görselini kullanma yetkiniz yok.")
        receipt_id = f"rcp_{uuid.uuid4().hex[:8]}"
        total_amount = 0.0
        created_items = []
        payer = user_id if user_id != "user_1" else (payload.paid_by or user_id)
        default_merchant = payload.merchant.strip() or "Market"

        for it in payload.items:
            if user_id != "user_1":
                _validate_user2_new_expense(
                    expense_scope=it.expense_scope,
                    paid_by=it.paid_by,
                    is_tas_ocagi=it.is_tas_ocagi,
                    card_id=None,
                    image_filename=None,
                    receipt_id=None,
                    ledger=ledger,
                    user_id=user_id,
                )
            item_date = (it.date or "").strip() or payload.date
            if item_date != payload.date:
                item_date = _require_reasonable_receipt_date(item_date, "item.date")
            clean_item_name = it.item_name.strip()
            if not clean_item_name:
                raise HTTPException(status_code=422, detail="Fiş kaleminin adı boş olamaz.")
            clean_category = (it.category or "").strip() or "Diğer"
            total_p = _require_total(it.quantity, it.unit_price, it.total_price)
            merch_str = (it.merchant or "").strip() or default_merchant
            exp_obj = {
                "id": f"exp_{uuid.uuid4().hex[:8]}",
                "receipt_id": receipt_id,
                "date": item_date,
                "merchant": merch_str,
                "merchant_tag": normalize_merchant_tag(merch_str),
                "item_name": clean_item_name,
                "category": clean_category,
                "quantity": it.quantity,
                "unit_price": round(it.unit_price, 2),
                "total_price": total_p,
                "payment_method": payload.payment_method,
                "expense_scope": "ortak" if user_id != "user_1" else it.expense_scope,
                "paid_by": user_id if user_id != "user_1" else (it.paid_by or payer),
                "is_tas_ocagi": False if user_id != "user_1" else it.is_tas_ocagi,
                "is_bag": it.is_bag,
                "image_filename": payload.image_filename or "",
                "notes": it.notes or payload.notes,
                "created_at": datetime.now().isoformat(),
            }
            if bool(ledger.get("settings", {}).get("enforce_special_rules", True)):
                enforce_bill_and_special_rules(exp_obj)
            if user_id != "user_1" and not is_shared_visible_expense(exp_obj):
                raise HTTPException(
                    status_code=403,
                    detail="2. Kullanıcı yalnızca Ortak harcama ekleyebilir; şahsi, Vodafone veya Taş Ocağı kaydı ekleyemez.",
                )
            total_amount += exp_obj["total_price"]
            created_items.append(exp_obj)

        receipt_obj = {
            "id": receipt_id,
            "date": payload.date,
            "merchant": default_merchant,
            "merchant_tag": normalize_merchant_tag(default_merchant),
            "source_type": payload.source_type,
            "payment_method": payload.payment_method,
            "paid_by": payer,
            "image_filename": payload.image_filename or "",
            "item_count": len(created_items),
            "total_amount": round(total_amount, 2),
            "notes": payload.notes,
            "created_at": datetime.now().isoformat(),
        }

        ledger["receipts"].insert(0, receipt_obj)
        ledger["expenses"] = created_items + ledger["expenses"]
        save_ledger(ledger)
        _reseal_closings(ledger, sorted({x["date"] for x in created_items}))
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "receipt": receipt_obj, "items_added": len(created_items), "summary": summary}


# --- Incomes & Bank Deductions ---

@app.post("/api/incomes")
def add_income(item: IncomeCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Gelir ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    item.date = _require_iso_date(item.date)
    with ledger_lock():
        ledger = load_ledger()
        new_inc = {
            "id": f"inc_{uuid.uuid4().hex[:8]}",
            "user_id": user_id,
            "date": item.date,
            "title": item.title,
            "category": item.category,
            "amount": round(item.amount, 2),
            "gross_earned": round(item.gross_earned, 2) if item.gross_earned is not None else None,
            "payroll_deduction": round(item.payroll_deduction, 2) if item.payroll_deduction is not None else None,
            "notes": item.notes,
            "created_at": datetime.now().isoformat(),
        }
        ledger["incomes"].insert(0, new_inc)
        save_ledger(ledger)
        _reseal_closings(ledger, [new_inc["date"]])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": new_inc, "summary": summary}


@app.post("/api/payroll")
def add_payroll_with_kmh(payload: PayrollWithBankDeductionCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Maaş kaydı yetkisi yalnızca 1. Kullanıcıya aittir.")
    payload.date = _require_iso_date(payload.date)
    with ledger_lock():
        ledger = load_ledger()
        new_inc = {
            "id": f"inc_{uuid.uuid4().hex[:8]}",
            "user_id": user_id,
            "date": payload.date,
            "title": payload.title,
            "category": "Maaş (Net)",
            "amount": round(payload.net_received, 2),
            "gross_earned": round(payload.gross_earned, 2),
            "payroll_deduction": round(payload.payroll_deduction, 2),
            "notes": payload.notes,
            "created_at": datetime.now().isoformat(),
        }
        ledger["incomes"].insert(0, new_inc)

        created_ded = None
        if payload.kmh_bank_deduction > 0:
            created_ded = {
                "id": f"ded_{uuid.uuid4().hex[:8]}",
                "user_id": user_id,
                "date": payload.date,
                "title": f"{payload.title} — {payload.kmh_category}",
                "category": payload.kmh_category,
                "bank_name": payload.bank_name,
                "amount": round(payload.kmh_bank_deduction, 2),
                "notes": payload.notes or "Maaş sonrası otomatik banka/ek hesap kesintisi",
                "created_at": datetime.now().isoformat(),
            }
            ledger["bank_deductions"].insert(0, created_ded)

        save_ledger(ledger)
        _reseal_closings(ledger, [new_inc["date"]])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "income": new_inc, "deduction": created_ded, "summary": summary}


@app.delete("/api/incomes/{item_id}")
def delete_income(item_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Gelir silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        removed = _remove_by_id(ledger, "incomes", item_id, "Gelir kaydı bulunamadı.")
        save_ledger(ledger)
        _reseal_closings(ledger, [removed.get("date", "")])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


@app.put("/api/incomes/{item_id}")
def update_income(item_id: str, payload: IncomeUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Gelir düzenleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        original_date = next((x.get("date", "") for x in ledger.get("incomes", []) if x.get("id") == item_id), "")
        item = _update_by_id(ledger, "incomes", item_id, payload, "Gelir kaydı bulunamadı.")
        save_ledger(ledger)
        _reseal_closings(ledger, [original_date, item.get("date", "")])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": item, "summary": summary}


@app.post("/api/bank-deductions")
def add_bank_deduction(item: BankDeductionCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Banka kesintisi ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    item.date = _require_iso_date(item.date)
    with ledger_lock():
        ledger = load_ledger()
        new_ded = {
            "id": f"ded_{uuid.uuid4().hex[:8]}",
            "user_id": user_id,
            "date": item.date,
            "title": item.title,
            "category": item.category,
            "bank_name": item.bank_name,
            "amount": round(item.amount, 2),
            "notes": item.notes,
            "created_at": datetime.now().isoformat(),
        }
        ledger["bank_deductions"].insert(0, new_ded)
        save_ledger(ledger)
        _reseal_closings(ledger, [new_ded["date"]])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": new_ded, "summary": summary}


@app.delete("/api/bank-deductions/{item_id}")
def delete_bank_deduction(item_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Banka kesintisi silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        removed = _remove_by_id(ledger, "bank_deductions", item_id, "Banka kesintisi bulunamadı.")
        save_ledger(ledger)
        _reseal_closings(ledger, [removed.get("date", "")])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


@app.put("/api/bank-deductions/{item_id}")
def update_bank_deduction(item_id: str, payload: BankDeductionUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Banka kesintisi düzenleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        original_date = next((x.get("date", "") for x in ledger.get("bank_deductions", []) if x.get("id") == item_id), "")
        item = _update_by_id(ledger, "bank_deductions", item_id, payload, "Banka kesintisi bulunamadı.")
        save_ledger(ledger)
        _reseal_closings(ledger, [original_date, item.get("date", "")])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": item, "summary": summary}


# --- Credit Cards & Hand/Gold Debts ---

@app.post("/api/credit-cards")
def add_credit_card(item: CreditCardCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Kredi kartı ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    if item.due_date:
        item.due_date = _require_iso_date(item.due_date, "due_date")
    with ledger_lock():
        ledger = load_ledger()
        rem = round(item.statement_debt - item.paid_amount, 2)
        new_cc = {
            "id": f"cc_{uuid.uuid4().hex[:8]}",
            "user_id": user_id,
            "card_name": item.card_name,
            "bank_name": item.bank_name,
            "statement_debt": round(item.statement_debt, 2),
            "min_payment": round(item.min_payment, 2),
            "due_date": item.due_date,
            "paid_amount": round(item.paid_amount, 2),
            "remaining_debt": max(0.0, rem),
            "notes": item.notes,
            "payments": [],
            "created_at": datetime.now().isoformat(),
        }
        ledger["credit_cards"].insert(0, new_cc)
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": new_cc, "summary": summary}


@app.post("/api/credit-cards/{card_id}/pay")
def pay_credit_card(card_id: str, payment: DebtPaymentInput, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Kredi kartı ödeme yetkisi yalnızca 1. Kullanıcıya aittir.")
    if payment.date:
        payment.date = _require_iso_date(payment.date)
    with ledger_lock():
        ledger = load_ledger()
        for card in ledger["credit_cards"]:
            if card.get("id") == card_id:
                card["paid_amount"] = round(float(card.get("paid_amount") or 0) + payment.amount, 2)
                card["remaining_debt"] = max(0.0, round(float(card.get("statement_debt") or 0) - card["paid_amount"], 2))
                card.setdefault("payments", []).insert(0, {
                    "date": payment.date or datetime.now().strftime("%Y-%m-%d"),
                    "amount": round(payment.amount, 2),
                    "notes": payment.notes,
                })
                save_ledger(ledger)
                _, summary = compute_summary(ledger, viewer_user_id=user_id)
                return {"status": "ok", "item": card, "summary": summary}
        raise HTTPException(status_code=404, detail="Kredi kartı kaydı bulunamadı.")


@app.put("/api/credit-cards/{card_id}")
def update_credit_card(card_id: str, payload: CreditCardUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Kredi kartı düzenleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        old_card = next((c for c in ledger.get("credit_cards", []) if c.get("id") == card_id), None)
        old_statement = round(float((old_card or {}).get("statement_debt", 0) or 0), 2)
        is_new_statement = bool(payload.new_statement)
        # new_statement bir kayıt alanı değil, yalnızca işlemin niyetidir; karta yazılmasın.
        card = _update_by_id(ledger, "credit_cards", card_id, payload.model_copy(update={"new_statement": None}),
                             "Kredi kartı kaydı bulunamadı.", ("due_date",))
        card["statement_debt"] = round(float(card.get("statement_debt") or 0), 2)
        # Kullanıcı "yeni ekstre" dediyse önceki ekstreye ait ödemeler arşive taşınır;
        # kalan borç yalnız yeni ekstrenin ödemeleriyle hesaplanır. Arşiv tutarı kasadan
        # düşmeye devam eder (cüzdan değişmez). İşaret yoksa (ör. tutar düzeltmesi) ödemelere dokunulmaz.
        prior_paid = round(max(0.0, float(card.get("paid_amount", 0) or 0)), 2)
        if is_new_statement and prior_paid > 0:
            ledger.setdefault("archived_debt_payments", []).append({
                "id": f"adp_{uuid.uuid4().hex[:8]}",
                "source_type": "credit_card",
                "source_id": card.get("id", card_id),
                "label": card.get("card_name") or card.get("bank_name") or "",
                "asset_type": "TRY",
                "paid_amount": prior_paid,
                "tl_amount": prior_paid,
                "reason": "new_statement",
                "previous_statement_debt": old_statement,
                "payments": card.get("payments", []) or [],
                "deleted_at": datetime.now().isoformat(),
            })
            card["paid_amount"] = 0.0
            card["payments"] = []
        card["remaining_debt"] = max(0.0, round(card["statement_debt"] - float(card.get("paid_amount") or 0), 2))
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": card, "summary": summary}


@app.delete("/api/credit-cards/{card_id}")
def delete_credit_card(card_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Kredi kartı silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        removed = _remove_by_id(ledger, "credit_cards", card_id, "Kredi kartı kaydı bulunamadı.")
        paid_tl = round(max(0.0, float(removed.get("paid_amount", 0) or 0)), 2)
        if paid_tl > 0:
            ledger.setdefault("archived_debt_payments", []).append({
                "id": f"adp_{uuid.uuid4().hex[:8]}",
                "source_type": "credit_card",
                "source_id": removed.get("id", card_id),
                "label": removed.get("card_name") or removed.get("bank_name") or "",
                "asset_type": "TRY",
                "paid_amount": paid_tl,
                "tl_amount": paid_tl,
                "deleted_at": datetime.now().isoformat(),
            })
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


@app.post("/api/hand-debts")
def add_hand_debt(item: HandDebtCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Elden borç ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    item.borrow_date = _require_iso_date(item.borrow_date, "borrow_date")
    if item.due_date:
        item.due_date = _require_iso_date(item.due_date, "due_date")
    with ledger_lock():
        ledger = load_ledger()
        rem = max(0.0, round(item.borrowed_amount - item.paid_amount, 4))
        payments: List[Dict[str, Any]] = []
        if item.paid_amount > 0 and item.asset_type != "TRY":
            # Cüzdan altın/döviz ödemesini ödeme kaydının TL karşılığından düşer.
            rate = get_asset_rate(item.asset_type, ledger.get("settings", {}).get("gold_prices", {}) or {})
            if rate is None:
                raise HTTPException(
                    status_code=422,
                    detail="Bu altın/döviz için kur girilmemiş. Ödenmiş kısmı kaydetmek için önce kuru girin.",
                )
            payments.append({
                "date": item.borrow_date,
                "amount": round(item.paid_amount, 4),
                "notes": "Kayıt sırasında ödenmiş",
                "tl_amount": round(item.paid_amount * rate, 2),
                "unit_rate_tl": round(rate, 4),
            })
        new_hd = {
            "id": f"hd_{uuid.uuid4().hex[:8]}",
            "user_id": user_id,
            "subtab": item.subtab,
            "creditor": item.creditor,
            "asset_type": item.asset_type,
            "asset_label": item.asset_label,
            "borrowed_amount": round(item.borrowed_amount, 4),
            "paid_amount": round(item.paid_amount, 4),
            "remaining_amount": rem,
            "borrow_date": item.borrow_date,
            "due_date": item.due_date,
            "notes": item.notes,
            "payments": payments,
            "created_at": datetime.now().isoformat(),
        }
        ledger["hand_debts"].insert(0, new_hd)
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": new_hd, "summary": summary}


@app.post("/api/hand-debts/{debt_id}/pay")
def pay_hand_debt(debt_id: str, payment: DebtPaymentInput, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Elden borç ödeme yetkisi yalnızca 1. Kullanıcıya aittir.")
    if payment.date:
        payment.date = _require_iso_date(payment.date)
    with ledger_lock():
        ledger = load_ledger()
        for hd in ledger["hand_debts"]:
            if hd.get("id") == debt_id:
                asset = hd.get("asset_type", "TRY")
                payment_entry: Dict[str, Any] = {
                    "date": payment.date or datetime.now().strftime("%Y-%m-%d"),
                    "amount": round(payment.amount, 4),
                    "notes": payment.notes,
                }
                if asset == "TRY":
                    payment_entry["tl_amount"] = round(
                        float(payment.tl_amount) if payment.tl_amount is not None else float(payment.amount),
                        2,
                    )
                elif payment.tl_amount is not None:
                    payment_entry["tl_amount"] = round(float(payment.tl_amount), 2)
                    if payment.amount > 0:
                        payment_entry["unit_rate_tl"] = round(float(payment.tl_amount) / float(payment.amount), 4)
                else:
                    prices = ledger.get("settings", {}).get("gold_prices", {}) or {}
                    unit_rate = get_asset_rate(asset, prices)
                    if unit_rate is None:
                        # Kur yoksa ödeme sessizce TL karşılıksız kaydedilmesin (cüzdandan düşmeden kalırdı).
                        raise HTTPException(
                            status_code=422,
                            detail="Bu altın/döviz için kur girilmemiş. Ödemenin TL karşılığını yazın veya önce kuru girin.",
                        )
                    payment_entry["tl_amount"] = round(float(payment.amount) * unit_rate, 2)
                    payment_entry["unit_rate_tl"] = round(unit_rate, 4)
                hd["paid_amount"] = round(float(hd.get("paid_amount") or 0) + payment.amount, 4)
                hd["remaining_amount"] = max(0.0, round(float(hd.get("borrowed_amount") or 0) - hd["paid_amount"], 4))
                hd.setdefault("payments", []).insert(0, payment_entry)
                save_ledger(ledger)
                _, summary = compute_summary(ledger, viewer_user_id=user_id)
                return {"status": "ok", "item": hd, "summary": summary}
        raise HTTPException(status_code=404, detail="Elden borç kaydı bulunamadı.")


@app.put("/api/hand-debts/{debt_id}")
def update_hand_debt(debt_id: str, payload: HandDebtUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Elden borç düzenleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        hd = _update_by_id(ledger, "hand_debts", debt_id, payload, "Elden borç kaydı bulunamadı.", ("borrow_date", "due_date"))
        hd["remaining_amount"] = max(0.0, round(float(hd.get("borrowed_amount") or 0) - float(hd.get("paid_amount") or 0), 4))
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": hd, "summary": summary}


@app.delete("/api/hand-debts/{debt_id}")
def delete_hand_debt(debt_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Elden borç silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        removed = _remove_by_id(ledger, "hand_debts", debt_id, "Elden borç kaydı bulunamadı.")
        paid_tl = compute_hand_debt_paid_tl(removed)
        if paid_tl > 0:
            ledger.setdefault("archived_debt_payments", []).append({
                "id": f"adp_{uuid.uuid4().hex[:8]}",
                "source_type": "hand_debt",
                "source_id": removed.get("id", debt_id),
                "label": removed.get("creditor") or "",
                "asset_type": removed.get("asset_type", "TRY"),
                "paid_amount": round(float(removed.get("paid_amount", 0) or 0), 4),
                "tl_amount": paid_tl,
                "deleted_at": datetime.now().isoformat(),
            })
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


@app.put("/api/gold-prices")
def update_gold_prices(prices: GoldPricesUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Altın/döviz kurlarını yalnızca 1. Kullanıcı güncelleyebilir.")
    with ledger_lock():
        ledger = load_ledger()
        ledger["settings"]["gold_prices"] = {
            "gram_24": round(prices.gram_24, 2),
            "gram_22": round(prices.gram_22, 2),
            "ceyrek": round(prices.ceyrek, 2),
            "yarim": round(prices.yarim, 2),
            "tam": round(prices.tam, 2),
            "cumhuriyet": round(prices.cumhuriyet, 2),
            "usd": round(prices.usd, 2),
            "eur": round(prices.eur, 2),
            "last_updated": datetime.now().isoformat(),
        }
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "gold_prices": ledger["settings"]["gold_prices"], "summary": summary}


def _fetch_live_rates_from_web() -> Dict[str, Any]:
    """Fetches live USD/TRY, EUR/TRY and XAU/USD from public no-key APIs."""
    req_fx = urllib.request.Request(
        "https://open.er-api.com/v6/latest/USD",
        headers={"User-Agent": "Defterdar-Server/1.0", "Accept": "application/json"},
    )
    with urllib.request.urlopen(req_fx, timeout=10) as resp:
        fx_data = json.loads(resp.read().decode("utf-8"))
    rates = fx_data.get("rates") or {}
    usd_try = float(rates.get("TRY") or 0.0)
    usd_eur = float(rates.get("EUR") or 0.0)
    if usd_try <= 0 or usd_eur <= 0:
        raise ValueError("Döviz kurları alınamadı")
    eur_try = round(usd_try / usd_eur, 2)

    req_gold = urllib.request.Request(
        "https://api.gold-api.com/price/XAU",
        headers={"User-Agent": "Defterdar-Server/1.0", "Accept": "application/json"},
    )
    with urllib.request.urlopen(req_gold, timeout=10) as resp:
        gold_data = json.loads(resp.read().decode("utf-8"))
    xau_usd = float(gold_data.get("price") or 0.0)
    if xau_usd <= 0:
        raise ValueError("Ons altın fiyatı alınamadı")

    gram_24 = round((xau_usd / 31.1034768) * usd_try, 2)
    gram_22 = round(gram_24 * 0.916, 2)
    ceyrek = round(gram_24 * 1.63, 2)
    yarim = round(ceyrek * 2.0, 2)
    tam = round(ceyrek * 4.0, 2)
    cumhuriyet = round(gram_24 * 6.68, 2)
    return {
        "gram_24": gram_24,
        "gram_22": gram_22,
        "ceyrek": ceyrek,
        "yarim": yarim,
        "tam": tam,
        "cumhuriyet": cumhuriyet,
        "usd": round(usd_try, 2),
        "eur": eur_try,
        "source": "live",
    }


@app.get("/api/gold-prices/live")
def get_live_gold_prices(user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Canlı piyasa kurlarını yalnızca 1. Kullanıcı çekebilir.")
    try:
        return _fetch_live_rates_from_web()
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Canlı piyasa kurları alınamadı: {exc}")


class GoalCreate(ApiInput):
    title: str
    target_amount: float
    current_amount: float = 0.0
    target_date: str = ""


class GoalUpdate(ApiInput):
    title: Optional[str] = None
    target_amount: Optional[float] = None
    current_amount: Optional[float] = None
    add_amount: Optional[float] = None
    target_date: Optional[str] = None


@app.post("/api/goals")
def create_goal(payload: GoalCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Hedef ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    title = payload.title.strip()
    if not title or payload.target_amount <= 0:
        raise HTTPException(status_code=400, detail="Hedef adı ve pozitif hedef tutarı gerekli.")
    with ledger_lock():
        ledger = load_ledger()
        goal = {
            "id": f"goal_{uuid.uuid4().hex[:8]}",
            "title": title,
            "target_amount": round(payload.target_amount, 2),
            "current_amount": round(max(0.0, payload.current_amount), 2),
            "target_date": payload.target_date.strip(),
            "created_at": datetime.now().isoformat(),
        }
        ledger.setdefault("goals", []).append(goal)
        save_ledger(ledger)
    return {"status": "ok", "goal": goal}


@app.put("/api/goals/{goal_id}")
def update_goal(goal_id: str, payload: GoalUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Hedef düzenleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        goals = ledger.setdefault("goals", [])
        target = next((g for g in goals if g.get("id") == goal_id), None)
        if target is None:
            raise HTTPException(status_code=404, detail="Hedef bulunamadı.")
        if payload.title is not None and payload.title.strip():
            target["title"] = payload.title.strip()
        if payload.target_amount is not None and payload.target_amount > 0:
            target["target_amount"] = round(payload.target_amount, 2)
        if payload.current_amount is not None and payload.current_amount >= 0:
            target["current_amount"] = round(payload.current_amount, 2)
        if payload.add_amount is not None:
            target["current_amount"] = round(max(0.0, float(target.get("current_amount") or 0) + payload.add_amount), 2)
        if payload.target_date is not None:
            target["target_date"] = payload.target_date.strip()
        save_ledger(ledger)
    return {"status": "ok", "goal": target}


@app.delete("/api/goals/{goal_id}")
def delete_goal(goal_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Hedef silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        _remove_by_id(ledger, "goals", goal_id, "Hedef bulunamadı.")
        save_ledger(ledger)
    return {"status": "ok"}


# --- Budgets & Recurring ---

@app.put("/api/budgets")
def update_budgets(payload: BudgetsUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Bütçe limitlerini yalnızca 1. Kullanıcı değiştirebilir.")
    from rules import CATEGORY_GROUPS
    valid = {g["id"] for g in CATEGORY_GROUPS}
    with ledger_lock():
        ledger = load_ledger()
        budgets = ledger.setdefault("budgets", {})
        for gid, amount in payload.budgets.items():
            if gid not in valid or amount < 0:
                raise HTTPException(status_code=422, detail=f"Geçersiz bütçe: {gid}")
            if amount == 0:
                budgets.pop(gid, None)
            else:
                budgets[gid] = round(amount, 2)
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "budgets": budgets, "summary": summary}


def _cycle_start_of(ledger: Dict[str, Any], date_str: str) -> str:
    c_day = int(ledger.get("settings", {}).get("cycle_start_day", 15) or 15)
    return get_15_to_14_cycle(datetime.strptime(date_str, "%Y-%m-%d"), cycle_start_day=c_day)[0]


@app.post("/api/recurring")
def add_recurring(item: RecurringCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Tekrarlayan işlem ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    if item.mark_applied_date:
        item.mark_applied_date = _require_iso_date(item.mark_applied_date)
    with ledger_lock():
        ledger = load_ledger()
        rec = item.model_dump(exclude={"mark_applied_date"})
        rec.update(id=f"rec_{uuid.uuid4().hex[:8]}", user_id=user_id, amount=round(item.amount, 2),
                   applied_cycles=[], created_at=datetime.now().isoformat())
        if item.mark_applied_date:
            rec["applied_cycles"].append(_cycle_start_of(ledger, item.mark_applied_date))
        ledger.setdefault("recurring", []).insert(0, rec)
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": rec, "summary": summary}


@app.delete("/api/recurring/{rec_id}")
def delete_recurring(rec_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Tekrarlayan işlem silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        _remove_by_id(ledger, "recurring", rec_id, "Tekrarlayan işlem bulunamadı.")
        save_ledger(ledger)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


@app.post("/api/recurring/{rec_id}/apply")
def apply_recurring(rec_id: str, payload: RecurringApply, user_id: str = Depends(get_current_user_id)):
    """Tekrarlayan işlemi bu dönem için gerçek kayda dönüştürür (tutar bu sefere özel değiştirilebilir)."""
    _require_user_1(user_id, "Tekrarlayan işlem uygulama yetkisi yalnızca 1. Kullanıcıya aittir.")
    date_str = payload.date or datetime.now().strftime("%Y-%m-%d")
    date_str = _require_iso_date(date_str)
    with ledger_lock():
        ledger = load_ledger()
        rec = next((r for r in ledger.get("recurring", []) if r.get("id") == rec_id), None)
        if rec is None:
            raise HTTPException(status_code=404, detail="Tekrarlayan işlem bulunamadı.")
        cycle = _cycle_start_of(ledger, date_str)
        if cycle in rec.get("applied_cycles", []):
            raise HTTPException(status_code=409, detail="Bu dönem için zaten eklendi.")
        amount = payload.amount or float(rec["amount"])
        if rec["kind"] == "expense":
            item = ExpenseItemCreate(
                date=date_str, merchant=rec.get("merchant") or rec["title"], item_name=rec["title"],
                category=rec.get("category") or "Diğer", unit_price=amount, total_price=amount,
                payment_method=rec.get("payment_method", "Kredi Kartı"), expense_scope=rec.get("expense_scope", "ortak"),
                notes=rec.get("notes", ""), card_id=rec.get("card_id") or None)
            new_item = {
                "id": f"exp_{uuid.uuid4().hex[:8]}",
                "receipt_id": item.receipt_id or "",
                "date": item.date,
                "merchant": item.merchant,
                "merchant_tag": normalize_merchant_tag(item.merchant),
                "item_name": item.item_name,
                "category": item.category,
                "quantity": item.quantity,
                "unit_price": round(item.unit_price, 2),
                "total_price": round(amount, 2),
                "payment_method": item.payment_method,
                "expense_scope": item.expense_scope,
                "paid_by": item.paid_by or user_id,
                "is_tas_ocagi": item.is_tas_ocagi,
                "is_bag": item.is_bag,
                "image_filename": item.image_filename or "",
                "notes": item.notes,
                "card_id": item.card_id or "",
                "created_at": datetime.now().isoformat(),
            }
            if bool(ledger.get("settings", {}).get("enforce_special_rules", True)):
                enforce_bill_and_special_rules(new_item)
            ledger["expenses"].insert(0, new_item)
        elif rec["kind"] == "income":
            item = IncomeCreate(date=date_str, title=rec["title"], category=rec.get("category") or "Diğer Gelir",
                                amount=amount, notes=rec.get("notes", ""))
            ledger["incomes"].insert(0, {
                "id": f"inc_{uuid.uuid4().hex[:8]}",
                "user_id": user_id,
                "date": item.date,
                "title": item.title,
                "category": item.category,
                "amount": round(item.amount, 2),
                "gross_earned": round(item.gross_earned, 2) if item.gross_earned is not None else None,
                "payroll_deduction": round(item.payroll_deduction, 2) if item.payroll_deduction is not None else None,
                "notes": item.notes,
                "created_at": datetime.now().isoformat(),
            })
        else:
            item = BankDeductionCreate(date=date_str, title=rec["title"],
                                       category=rec.get("category") or "Banka Kesintisi / Masraf",
                                       bank_name=rec.get("bank_name", ""), amount=amount,
                                       notes=rec.get("notes", ""))
            ledger["bank_deductions"].insert(0, {
                "id": f"ded_{uuid.uuid4().hex[:8]}",
                "user_id": user_id,
                "date": item.date,
                "title": item.title,
                "category": item.category,
                "bank_name": item.bank_name,
                "amount": round(item.amount, 2),
                "notes": item.notes,
                "created_at": datetime.now().isoformat(),
            })
        rec.setdefault("applied_cycles", []).append(cycle)
        save_ledger(ledger)
        _reseal_closings(ledger, [date_str])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


# --- Aidat & Settlements ---

def _aidat_expense(item_name: str, amount: float, date_str: str, user_id: str, notes: str) -> Dict[str, Any]:
    """Ödenen aidatın harcama kaydı (nakit, ortak, kapsamı kilitli)."""
    return {
        "id": f"exp_{uuid.uuid4().hex[:8]}",
        "receipt_id": "",
        "date": date_str,
        "merchant": "Bina Yönetimi (Aidat)",
        "merchant_tag": "#AİDAT",
        "item_name": item_name,
        "category": "Fatura",
        "quantity": 1.0,
        "unit_price": round(amount, 2),
        "total_price": round(amount, 2),
        "payment_method": "Nakit / Banka Hesabı",
        "expense_scope": "ortak",
        "paid_by": user_id,
        "bill_subtype": "ev_ortak",
        "lock_scope": True,
        "is_bag": False,
        "notes": notes,
        "created_at": datetime.now().isoformat(),
    }


@app.post("/api/aidat")
def add_aidat_month(item: AidatCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Aidat ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        aidat_list = ledger.setdefault("aidat_ledger", [])
        m_label = f"{format_month_label(item.month_key)} Bina Aidatı"
        aidat_id = f"aidat_{uuid.uuid4().hex[:8]}"
        expense_id = ""
        p_date = ""

        if item.status == "paid":
            p_date = _require_iso_date(item.paid_date, "paid_date") if item.paid_date else datetime.now().strftime("%Y-%m-%d")
            exp_obj = _aidat_expense(m_label, item.amount, p_date, user_id, item.notes or "Aylık Bina Aidatı (Ortak Ev)")
            expense_id = exp_obj["id"]
            ledger["expenses"].insert(0, exp_obj)

        new_aidat = {
            "id": aidat_id,
            "month_key": item.month_key,
            "month_label": m_label,
            "amount": round(item.amount, 2),
            "status": item.status,
            "expense_scope": "ortak",
            "lock_scope": True,
            "paid_date": p_date,
            "expense_id": expense_id,
            "notes": item.notes,
            "created_at": datetime.now().isoformat(),
        }
        aidat_list.insert(0, new_aidat)
        save_ledger(ledger)
        if item.status == "paid":
            _reseal_closings(ledger, [p_date])
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": new_aidat, "summary": summary}


@app.post("/api/aidat/{aidat_id}/pay")
def mark_aidat_paid(aidat_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Aidat ödeme işaretleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        for a in ledger.setdefault("aidat_ledger", []):
            if a.get("id") == aidat_id:
                if a.get("status") == "paid":
                    _, summary = compute_summary(ledger, viewer_user_id=user_id)
                    return {"status": "ok", "item": a, "summary": summary}
                today_str = datetime.now().strftime("%Y-%m-%d")
                a["status"] = "paid"
                a["paid_date"] = today_str
                exp_obj = _aidat_expense(
                    f"{a.get('month_label', 'Bina Aidatı')} Ödemesi", float(a.get("amount", 500.0)), today_str,
                    user_id, a.get("notes", "Bina Aidatı Ödemesi"),
                )
                a["expense_id"] = exp_obj["id"]
                ledger["expenses"].insert(0, exp_obj)
                save_ledger(ledger)
                _reseal_closings(ledger, [today_str])
                _, summary = compute_summary(ledger, viewer_user_id=user_id)
                return {"status": "ok", "item": a, "summary": summary}
        raise HTTPException(status_code=404, detail="Aidat kaydı bulunamadı.")


@app.put("/api/aidat/{aidat_id}")
def update_aidat(aidat_id: str, payload: AidatUpdate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Aidat düzenleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        a = _update_by_id(ledger, "aidat_ledger", aidat_id, payload, "Aidat kaydı bulunamadı.", ())
        a["amount"] = round(float(a.get("amount") or 0), 2)
        touched_dates: List[str] = []
        if a.get("expense_id") and payload.amount is not None:  # ödenmiş aidatın harcama kaydı da güncellensin
            for e in ledger.get("expenses", []):
                if e.get("id") == a["expense_id"]:
                    e["unit_price"] = e["total_price"] = a["amount"]
                    touched_dates.append(e.get("date", ""))
        save_ledger(ledger)
        if touched_dates:
            _reseal_closings(ledger, touched_dates)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": a, "summary": summary}


@app.delete("/api/aidat/{aidat_id}")
def delete_aidat(aidat_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Aidat silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        target = _remove_by_id(ledger, "aidat_ledger", aidat_id, "Aidat kaydı bulunamadı.")
        touched_dates: List[str] = []
        if target.get("expense_id"):
            touched_dates = [e.get("date", "") for e in ledger.get("expenses", []) if e.get("id") == target["expense_id"]]
            ledger["expenses"] = [e for e in ledger.get("expenses", []) if e.get("id") != target["expense_id"]]
        save_ledger(ledger)
        if touched_dates:
            _reseal_closings(ledger, touched_dates)
        _, summary = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "summary": summary}


@app.post("/api/settlements")
def add_settlement(payload: SettlementCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Mahsuplaşma kaydı yetkisi yalnızca 1. Kullanıcıya aittir.")
    if payload.amount <= 0:
        raise HTTPException(status_code=400, detail="Mahsuplaşma tutarı sıfırdan büyük olmalıdır.")
    if (
        payload.from_user not in ("user_1", "user_2")
        or payload.to_user not in ("user_1", "user_2")
        or payload.from_user == payload.to_user
    ):
        raise HTTPException(status_code=400, detail="Geçersiz mahsuplaşma yönü.")
    settle_date = _require_iso_date(payload.date, "date") if payload.date else datetime.now().strftime("%Y-%m-%d")
    with ledger_lock():
        ledger = load_ledger()
        # Mahsuplaşma, o dönemdeki mevcut borcu (verilen yönde) aşamaz.
        _, cur = compute_summary(ledger, selected_cycle_start=payload.cycle_start, viewer_user_id=user_id)
        if cur.get("cycle_start") != payload.cycle_start:
            raise HTTPException(status_code=422, detail="Geçersiz dönem: mahsuplaşma için dönem bulunamadı.")
        stl_info = cur.get("settlement", {})
        net = float(stl_info.get("net_balance", 0.0) or 0.0)
        # net > 0: 2. kullanıcı → 1. kullanıcıya borçlu; net < 0: tersi
        owed = max(0.0, net) if payload.from_user == "user_2" else max(0.0, -net)
        if round(payload.amount, 2) > round(owed, 2) + 0.005:
            raise HTTPException(
                status_code=422,
                detail=f"Mahsuplaşma tutarı mevcut borcu aşamaz (bu yönde kalan borç: {owed:,.2f}).",
            )
        new_s = {
            "id": f"stl_{uuid.uuid4().hex[:8]}",
            "cycle_start": payload.cycle_start,
            "amount": round(payload.amount, 2),
            "from_user": payload.from_user,
            "to_user": payload.to_user,
            "date": settle_date,
            "notes": payload.notes,
            "created_at": datetime.now().isoformat(),
        }
        ledger.setdefault("settlements", []).insert(0, new_s)
        save_ledger(ledger)
        _reseal_closings(ledger, [new_s["cycle_start"], new_s["date"]])
        _, summary = compute_summary(ledger, selected_cycle_start=payload.cycle_start, viewer_user_id=user_id)
    return {"status": "ok", "item": new_s, "summary": summary}


# --- Categories & Custom Tabs ---

@app.post("/api/categories")
def add_category_or_tab(payload: CategoryAddInput, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Kategori ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    name = payload.name.strip()
    if not name:
        raise HTTPException(status_code=400, detail="Kategori veya sekme adı boş olamaz.")
    with ledger_lock():
        ledger = load_ledger()
        cats = ledger.setdefault("categories", {})

        if payload.group == "custom_tabs":
            custom_tabs = cats.setdefault("custom_tabs", [])
            if payload.parent_tab:
                for t in custom_tabs:
                    if t.get("name") == payload.parent_tab:
                        if name not in t.setdefault("subtabs", []):
                            t["subtabs"].append(name)
                        break
                else:
                    custom_tabs.append({"name": payload.parent_tab, "subtabs": ["Genel", name]})
            else:
                if not any(t.get("name") == name for t in custom_tabs):
                    custom_tabs.append({"name": name, "subtabs": ["Genel"]})
        else:
            target_list = cats.setdefault(payload.group, [])
            if name not in target_list:
                target_list.append(name)

        save_ledger(ledger)
    return {"status": "ok", "categories": ledger["categories"]}


@app.put("/api/categories/reorder")
def reorder_categories(payload: CategoryReorderInput, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Kategori sıralama yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        cats = ledger.setdefault("categories", {})
        if payload.group not in cats or not isinstance(cats[payload.group], list):
            raise HTTPException(status_code=400, detail="Geçersiz kategori grubu.")
        cats[payload.group] = payload.categories
        save_ledger(ledger)
    return {"status": "ok", "categories": ledger["categories"]}


@app.post("/api/categories/toggle-hide")
def toggle_hide_category(payload: CategoryAddInput, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Kategori gizleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        cats = ledger.setdefault("categories", {})
        hidden = cats.setdefault("hidden_categories", [])
        name = payload.name.strip()
        if name in hidden:
            hidden.remove(name)
        else:
            hidden.append(name)
        save_ledger(ledger)
    return {"status": "ok", "hidden_categories": hidden}


@app.post("/api/custom-entries")
def add_custom_entry(entry: CustomEntryCreate, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Özel kayıt ekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        new_entry = {
            "id": f"cst_{uuid.uuid4().hex[:8]}",
            "tab_name": entry.tab_name,
            "subtab_name": entry.subtab_name,
            "date": entry.date,
            "title": entry.title,
            "amount": round(entry.amount, 2),
            "unit": entry.unit,
            "notes": entry.notes,
            "created_at": datetime.now().isoformat(),
        }
        ledger.setdefault("custom_entries", []).insert(0, new_entry)
        save_ledger(ledger)
        safe_ledger, _ = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "item": new_entry, "ledger": safe_ledger}


@app.delete("/api/custom-entries/{entry_id}")
def delete_custom_entry(entry_id: str, user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "Özel kayıt silme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with ledger_lock():
        ledger = load_ledger()
        _remove_by_id(ledger, "custom_entries", entry_id, "Kayıt bulunamadı.")
        save_ledger(ledger)
        safe_ledger, _ = compute_summary(ledger, viewer_user_id=user_id)
    return {"status": "ok", "ledger": safe_ledger}


# --- PDF / Receipt Parser ---

@app.post("/api/parse-pdf")
async def parse_uploaded_pdf(
    file: Optional[UploadFile] = File(default=None),
    raw_text: Optional[str] = Form(default=None),
    default_date: Optional[str] = Form(default=None),
    user_id: str = Depends(get_current_user_id),
):
    extracted_text = ""
    filename = "Manuel Metin"
    saved_image_filename = ""

    if file is not None and file.filename:
        safe_orig = Path(file.filename).name
        filename = safe_orig
        extension = Path(safe_orig).suffix.lower()
        if extension not in {".pdf", ".jpg", ".jpeg", ".png", ".webp", ".bmp"}:
            raise HTTPException(status_code=415, detail="Desteklenmeyen dosya türü.")

        content = bytearray()
        while chunk := await file.read(min(64 * 1024, MAX_UPLOAD_BYTES + 1 - len(content))):
            content.extend(chunk)
            if len(content) > MAX_UPLOAD_BYTES:
                raise HTTPException(status_code=413, detail="Dosya boyut sınırını aşıyor.")
        content = bytes(content)
        try:
            await run_in_threadpool(validate_uploaded_content, extension, content)
        except UploadLimitExceededError as exc:
            raise HTTPException(status_code=413, detail=str(exc)) from exc
        except UploadValidationError as exc:
            raise HTTPException(status_code=415, detail=str(exc)) from exc

        prefix = "u2_" if user_id != "user_1" else ""
        saved_name = f"{prefix}{datetime.now().strftime('%Y%m%d_%H%M%S')}_{uuid.uuid4().hex[:6]}_{safe_orig}"
        save_path = UPLOADS_DIR / saved_name

        if extension == ".pdf":
            extracted_text = await run_in_threadpool(extract_text_from_pdf, content)
        else:
            saved_image_filename = saved_name
            st = (await run_in_threadpool(load_ledger)).get("settings", {})
            extracted_text = await run_in_threadpool(
                extract_text_from_image,
                content,
                auto_crop=bool(st.get("ocr_auto_crop", True)),
                auto_rotate=bool(st.get("ocr_auto_rotate", True)),
                target_short_edge=int(st.get("ocr_target_short_edge", 1200) or 1200),
            )

    if raw_text and raw_text.strip():
        extracted_text = f"{extracted_text}\n{raw_text}".strip()

    if not extracted_text.strip():
        raise HTTPException(
            status_code=400,
            detail="PDF veya fotoğraftan metin okunamadı. Doğrudan sohbet ekranından bana atabilirsin!"
        )

    parsed = parse_receipt_or_statement_text(extracted_text, default_date or "")
    if file is not None and file.filename:
        try:
            await run_in_threadpool(save_path.write_bytes, content)
        except Exception:
            save_path.unlink(missing_ok=True)
            raise
    parsed["filename"] = filename
    parsed["image_filename"] = saved_image_filename
    return parsed


_GIT_SYNC_LOCK = threading.Lock()


def _run_git(args: List[str], timeout: int = 30) -> subprocess.CompletedProcess:
    proc = subprocess.run(
        ["git", *args],
        cwd=str(BASE_DIR),
        capture_output=True,
        text=True,
        timeout=timeout,
    )
    if proc.returncode != 0:
        err = (proc.stderr or proc.stdout or f"exit code {proc.returncode}").strip()
        raise RuntimeError(f"git {' '.join(args)} hatası: {err}")
    return proc


def _github_repo_is_public(repo: str) -> bool:
    """Depo anahtarsız görülebiliyorsa herkese açıktır. Emin olunamazsa hata verir (yedek gönderilmez)."""
    try:
        _fetch_github_json(f"https://api.github.com/repos/{repo}", None)
        return True
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            return False
        raise RuntimeError(f"depo görünürlüğü doğrulanamadı (HTTP {exc.code})") from exc


@app.post("/api/github-sync")
def sync_to_github(user_id: str = Depends(get_current_user_id)):
    _require_user_1(user_id, "GitHub yedekleme yetkisi yalnızca 1. Kullanıcıya aittir.")
    with _GIT_SYNC_LOCK:
        try:
            branch = _run_git(["rev-parse", "--abbrev-ref", "HEAD"], timeout=10).stdout.strip()
            if branch != "main":
                # `push origin main` başka daldaki kaydı göndermez; yedek alınmış gibi görünürdü.
                raise HTTPException(
                    status_code=409,
                    detail=f"Yedek alınmadı: sunucu deposu 'main' yerine '{branch}' dalında.",
                )
            if _github_repo_is_public(_detect_github_repo()):
                raise HTTPException(
                    status_code=409,
                    detail="Yedek alınmadı: GitHub deposu herkese açık; defter ve PIN bilgileri yayımlanırdı.",
                )
            with ledger_lock():
                paths: List[str] = []
                if DATA_FILE.exists():
                    paths.append("data/defterdar.json")
                if CLOSINGS_DIR.exists():
                    paths.append("data/closings/")

                if paths:
                    _run_git(["add", *paths], timeout=15)
                    staged = _run_git(["diff", "--cached", "--name-only", "--", *paths], timeout=10)
                    has_staged_changes = bool(staged.stdout.strip())
                else:
                    has_staged_changes = False

                if has_staged_changes:
                    commit_msg = f"chore(ledger): muhasebe kayitlarini guncelle ({datetime.now().strftime('%Y-%m-%d %H:%M')})"
                    _run_git(["commit", "-m", commit_msg, "--", *paths], timeout=15)

            _run_git(["fetch", "origin", "main"], timeout=30)
            ahead_count = int(_run_git(["rev-list", "--count", "origin/main..HEAD"], timeout=10).stdout.strip() or "0")
            behind_count = int(_run_git(["rev-list", "--count", "HEAD..origin/main"], timeout=10).stdout.strip() or "0")

            if ahead_count == 0 and behind_count == 0:
                return {"status": "ok", "message": "Tüm muhasebe kayıtları zaten GitHub'da güncel."}

            if behind_count > 0:
                with ledger_lock():
                    try:
                        _run_git(["rebase", "--autostash", "origin/main"], timeout=30)
                    except RuntimeError:
                        subprocess.run(
                            ["git", "rebase", "--abort"],
                            cwd=str(BASE_DIR),
                            capture_output=True,
                            text=True,
                            timeout=15,
                        )
                        raise

            if ahead_count > 0:
                _run_git(["push", "origin", "main"], timeout=30)
                return {
                    "status": "ok",
                    "message": "Muhasebe kayıtları Private GitHub repona (lyldz/defterdar) başarıyla yedeklendi!",
                }

            return {"status": "ok", "message": "Sunucu GitHub'daki son değişikliklerle güncellendi; gönderilecek yeni kayıt yok."}
        except HTTPException:
            raise
        except Exception as exc:
            raise HTTPException(status_code=500, detail=f"GitHub senkronizasyon hatası: {exc}")


_RELEASE_CACHE_LOCK = threading.Lock()
_RELEASE_CACHE: Dict[str, Any] = {"ts": 0.0, "data": None}
_RELEASE_CACHE_TTL_SEC = 600.0
_TAG_SAFE_RE = re.compile(r"^[A-Za-z0-9._-]{1,40}$")
APK_CACHE_DIR = BASE_DIR / "data" / "apk_cache"
_APK_CACHE_LOCK = threading.Lock()


def _parse_version_code(tag: str) -> int:
    """Convert release tag like 'v101.07' or '101.07' into integer versionCode (10107)."""
    cleaned = (tag or "").strip()
    if cleaned.lower().startswith("v"):
        cleaned = cleaned[1:]
    # Strip pre-release/build suffixes if any (e.g. -rc1)
    cleaned = re.split(r"[-+]", cleaned, maxsplit=1)[0]
    parts = [p for p in cleaned.split(".") if p.isdigit()]
    if len(parts) == 2:
        return int(parts[0]) * 100 + int(parts[1])
    if len(parts) >= 3:
        return int(parts[0]) * 10000 + int(parts[1]) * 100 + int(parts[2])
    if len(parts) == 1:
        return int(parts[0])
    return 0


def _detect_github_repo() -> str:
    env_repo = (os.environ.get("DEFTERDAR_GITHUB_REPO") or "").strip()
    if env_repo and "/" in env_repo:
        return env_repo
    try:
        proc = subprocess.run(
            ["git", "remote", "get-url", "origin"],
            cwd=str(BASE_DIR),
            capture_output=True,
            text=True,
            timeout=5,
        )
        url = (proc.stdout or "").strip()
        m = re.search(r"github\.com[:/]([^/]+/[^/.]+?)(?:\.git)?$", url)
        if m:
            return m.group(1)
    except Exception:
        pass
    return "lyldz/defterdar"


def _extract_token_from_git_url(url: str) -> Optional[str]:
    m = re.match(r"^https?://(?:[^:@/]+:)?([^@/]+)@github\.com/", (url or "").strip())
    if m:
        tok = m.group(1).strip()
        if tok and tok.lower() not in ("x-access-token", "oauth2", "git"):
            return tok
    return None


def _resolve_home_dir() -> str:
    env_home = (os.environ.get("HOME") or "").strip()
    if env_home:
        return env_home
    try:
        pw_dir = pwd.getpwuid(os.getuid()).pw_dir
        if pw_dir:
            return pw_dir
    except Exception:
        pass
    return "/root"


def _subprocess_env() -> Dict[str, str]:
    env = dict(os.environ)
    home = _resolve_home_dir()
    env.setdefault("HOME", home)
    env.setdefault("GH_CONFIG_DIR", str(Path(home) / ".config" / "gh"))
    return env


def _read_gh_hosts_token(home_dir: str) -> Optional[str]:
    cfg_dir = (os.environ.get("GH_CONFIG_DIR") or "").strip()
    candidates = []
    if cfg_dir:
        candidates.append(Path(cfg_dir) / "hosts.yml")
    candidates.append(Path(home_dir) / ".config" / "gh" / "hosts.yml")
    for hosts_path in candidates:
        try:
            if not hosts_path.is_file():
                continue
            text = hosts_path.read_text(encoding="utf-8", errors="ignore")
            m = re.search(r"^\s*oauth_token:\s*(\S+)\s*$", text, flags=re.MULTILINE)
            if m:
                tok = m.group(1).strip().strip("'\"")
                if tok:
                    return tok
        except Exception:
            pass
    return None


def _get_github_token() -> Optional[str]:
    for key in ("DEFTERDAR_GITHUB_TOKEN", "GITHUB_TOKEN", "GH_TOKEN"):
        val = (os.environ.get(key) or "").strip()
        if val:
            return val
    # 1) Direct read of gh hosts.yml (works reliably under systemd where HOME may be unset)
    tok = _read_gh_hosts_token(_resolve_home_dir())
    if tok:
        return tok
    sub_env = _subprocess_env()
    # 2) gh CLI token
    try:
        proc = subprocess.run(
            ["gh", "auth", "token"],
            cwd=str(BASE_DIR),
            env=sub_env,
            capture_output=True,
            text=True,
            timeout=5,
        )
        tok = (proc.stdout or "").strip()
        if proc.returncode == 0 and tok:
            return tok
    except Exception:
        pass
    # 3) Token embedded in git remote origin URL (e.g. https://<token>@github.com/...)
    try:
        proc = subprocess.run(
            ["git", "remote", "get-url", "origin"],
            cwd=str(BASE_DIR),
            env=sub_env,
            capture_output=True,
            text=True,
            timeout=5,
        )
        tok = _extract_token_from_git_url(proc.stdout or "")
        if tok:
            return tok
    except Exception:
        pass
    # 4) Git credential helper (~/.git-credentials etc.) used by git push
    try:
        proc = subprocess.run(
            ["git", "credential", "fill"],
            cwd=str(BASE_DIR),
            env=sub_env,
            input="protocol=https\nhost=github.com\n\n",
            capture_output=True,
            text=True,
            timeout=5,
        )
        if proc.returncode == 0:
            for line in (proc.stdout or "").splitlines():
                if line.startswith("password="):
                    tok = line.split("=", 1)[1].strip()
                    if tok:
                        return tok
    except Exception:
        pass
    return None


def _github_api_headers(token: Optional[str], accept: str = "application/vnd.github+json") -> Dict[str, str]:
    headers = {
        "Accept": accept,
        "User-Agent": "Defterdar-Server/1.0",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    return headers


def _fetch_github_json(url: str, token: Optional[str]) -> Any:
    req = urllib.request.Request(url, headers=_github_api_headers(token))
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _extract_release_payload(rel: Dict[str, Any]) -> Dict[str, Any]:
    tag = str(rel.get("tag_name") or "").strip()
    version_name = tag[1:] if tag.lower().startswith("v") else tag
    version_code = _parse_version_code(tag)
    assets = rel.get("assets") or []
    apk_asset = next(
        (a for a in assets if str(a.get("name") or "").lower().endswith(".apk")),
        None,
    )
    return {
        "tag": tag,
        "version_name": version_name,
        "version_code": version_code,
        "release_notes": str(rel.get("body") or "").strip(),
        "apk_name": str(apk_asset.get("name") or "") if apk_asset else "",
        "apk_size": int(apk_asset.get("size") or 0) if apk_asset else 0,
        "has_apk": apk_asset is not None,
        "published_at": str(rel.get("published_at") or ""),
        "download_path": f"/api/app/download-apk/{tag}" if (tag and apk_asset) else "",
    }


def _file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest()


def _is_valid_cached_apk(path: Path, expected_size: int) -> bool:
    try:
        if not path.is_file():
            return False
        size = path.stat().st_size
        if size <= 0:
            return False
        if expected_size > 0 and size != expected_size:
            return False
        with path.open("rb") as f:
            return f.read(4) == b"PK\x03\x04"
    except Exception:
        return False


def _download_and_cache_apk(
    clean_tag: str,
    asset_url: str,
    token: Optional[str],
    expected_size: int,
) -> Tuple[Path, str]:
    APK_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    cache_path = APK_CACHE_DIR / f"{clean_tag}.apk"

    with _APK_CACHE_LOCK:
        if _is_valid_cached_apk(cache_path, expected_size):
            return cache_path, _file_sha256(cache_path)

        tmp_path = APK_CACHE_DIR / f".{clean_tag}.{uuid.uuid4().hex[:6]}.part"
        req = urllib.request.Request(
            asset_url,
            headers=_github_api_headers(token, accept="application/octet-stream"),
        )
        digest = hashlib.sha256()
        written = 0
        magic = b""
        try:
            with urllib.request.urlopen(req, timeout=90) as upstream, tmp_path.open("wb") as out:
                while True:
                    chunk = upstream.read(65536)
                    if not chunk:
                        break
                    if len(magic) < 4:
                        need = 4 - len(magic)
                        magic += chunk[:need]
                    out.write(chunk)
                    digest.update(chunk)
                    written += len(chunk)
                out.flush()
                os.fsync(out.fileno())
        except HTTPException:
            tmp_path.unlink(missing_ok=True)
            raise
        except Exception as exc:
            tmp_path.unlink(missing_ok=True)
            raise HTTPException(status_code=502, detail=f"APK indirilemedi: {exc}")

        if magic[:4] != b"PK\x03\x04" or written <= 0 or (expected_size > 0 and written != expected_size):
            tmp_path.unlink(missing_ok=True)
            raise HTTPException(status_code=502, detail="GitHub'dan indirilen APK dosyası bozuk veya eksik.")

        os.replace(tmp_path, cache_path)
        sha256 = digest.hexdigest()

        try:
            cached_apks = sorted(
                APK_CACHE_DIR.glob("*.apk"),
                key=lambda p: p.stat().st_mtime,
                reverse=True,
            )
            for old_apk in cached_apks[2:]:
                old_apk.unlink(missing_ok=True)
        except Exception:
            pass

        return cache_path, sha256


@app.get("/api/app/latest-release")
def get_latest_app_release(force: bool = False):
    """Return latest GitHub release metadata for Android in-app updater and background notifications."""
    now = time.time()
    with _RELEASE_CACHE_LOCK:
        cached = _RELEASE_CACHE.get("data")
        if not force and cached is not None and (now - float(_RELEASE_CACHE.get("ts") or 0.0)) < _RELEASE_CACHE_TTL_SEC:
            return cached

    repo = _detect_github_repo()
    token = _get_github_token()
    try:
        releases = _fetch_github_json(f"https://api.github.com/repos/{repo}/releases?per_page=10", token)
        if not isinstance(releases, list):
            releases = []
    except urllib.error.HTTPError as exc:
        if exc.code in (401, 403, 404) and not token:
            raise HTTPException(
                status_code=502,
                detail="Sunucuda GitHub erişim anahtarı (token) bulunamadı. Sunucu servisini kontrol edin.",
            )
        raise HTTPException(status_code=502, detail=f"GitHub sürüm sorgusu başarısız (HTTP {exc.code}).")
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"GitHub sürüm sorgusu başarısız: {exc}")

    candidates = [
        _extract_release_payload(r)
        for r in releases
        if isinstance(r, dict) and not r.get("draft", False)
    ]
    if not candidates:
        raise HTTPException(status_code=404, detail="Henüz yayınlanmış bir Android sürümü bulunamadı.")

    apk_candidates = [c for c in candidates if c["has_apk"]]
    pool = apk_candidates if apk_candidates else candidates
    best = max(pool, key=lambda c: c["version_code"])

    with _RELEASE_CACHE_LOCK:
        _RELEASE_CACHE["ts"] = now
        _RELEASE_CACHE["data"] = best
    return best


@app.get("/api/app/download-apk/{tag}")
def download_release_apk(tag: str):
    """Stream the signed release APK for the given tag through the server (keeps GitHub tokens off-device)."""
    clean_tag = (tag or "").strip()
    if not _TAG_SAFE_RE.match(clean_tag):
        raise HTTPException(status_code=400, detail="Geçersiz sürüm etiketi.")

    repo = _detect_github_repo()
    token = _get_github_token()
    try:
        rel = _fetch_github_json(f"https://api.github.com/repos/{repo}/releases/tags/{clean_tag}", token)
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            if not token:
                raise HTTPException(
                    status_code=502,
                    detail="Sunucuda GitHub erişim anahtarı (token) bulunamadı. Sunucu servisini kontrol edin.",
                )
            raise HTTPException(status_code=404, detail=f"{clean_tag} sürümü bulunamadı.")
        raise HTTPException(status_code=502, detail=f"GitHub sürümü alınamadı (HTTP {exc.code}).")
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"GitHub sürümü alınamadı: {exc}")

    assets = rel.get("assets") or [] if isinstance(rel, dict) else []
    apk_asset = next(
        (a for a in assets if str(a.get("name") or "").lower().endswith(".apk")),
        None,
    )
    if not apk_asset:
        raise HTTPException(status_code=404, detail=f"{clean_tag} sürümünde APK dosyası bulunamadı.")

    asset_url = str(apk_asset.get("url") or apk_asset.get("browser_download_url") or "")
    apk_name = str(apk_asset.get("name") or f"defterdar-{clean_tag}.apk")
    apk_size = int(apk_asset.get("size") or 0)
    if not asset_url:
        raise HTTPException(status_code=404, detail="APK indirme bağlantısı bulunamadı.")

    cache_path, sha256 = _download_and_cache_apk(clean_tag, asset_url, token, apk_size)
    return FileResponse(
        path=str(cache_path),
        media_type="application/vnd.android.package-archive",
        filename=apk_name,
        headers={
            "X-APK-SHA256": sha256,
            "Cache-Control": "no-store",
        },
    )


@app.get("/")
def serve_root():
    return {"service": "Defterdar API", "status": "ok"}
