import hashlib
import hmac
import json
import logging
import os
import re
import secrets
import tempfile
import threading
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, Iterator

from rules import CATEGORY_GROUPS, DEFAULT_EXPENSE_CATEGORIES, normalize_ledger_dates
from settings_schema import sanitize_settings

BASE_DIR = Path(__file__).resolve().parent
DATA_FILE = BASE_DIR / "data" / "defterdar.json"
BACKUPS_DIR = BASE_DIR / "data" / "backups"
CLOSINGS_DIR = BASE_DIR / "data" / "closings"
UPLOADS_DIR = BASE_DIR / "uploads"

for _d in (DATA_FILE.parent, BACKUPS_DIR, CLOSINGS_DIR, UPLOADS_DIR):
    _d.mkdir(parents=True, exist_ok=True)

_FILE_LOCK = threading.RLock()


class LedgerCorruptError(RuntimeError):
    """Raised when the primary ledger cannot be decoded or has an invalid shape."""


class LedgerBackupError(RuntimeError):
    """Raised when a required backup cannot be written."""


class InvalidLedgerBackupError(ValueError):
    """Raised when a requested recovery backup is missing or invalid."""


class InvalidRecoveryPinError(ValueError):
    """Raised when the owner PIN does not match the selected recovery backup."""


class LedgerRestoreError(RuntimeError):
    """Raised when restoring a valid backup cannot safely complete."""


@contextmanager
def ledger_lock() -> Iterator[None]:
    """Acquire the shared reentrant ledger lock across read-modify-write cycles."""
    with _FILE_LOCK:
        yield


_PIN_SCRYPT_N = 2**14
_PIN_SCRYPT_R = 8
_PIN_SCRYPT_P = 1
_PIN_SALT_BYTES = 16
_PIN_HASH_BYTES = 32


def hash_pin(pin: str) -> str:
    salt = secrets.token_bytes(_PIN_SALT_BYTES)
    digest = hashlib.scrypt(
        pin.strip().encode("utf-8"),
        salt=salt,
        n=_PIN_SCRYPT_N,
        r=_PIN_SCRYPT_R,
        p=_PIN_SCRYPT_P,
        dklen=_PIN_HASH_BYTES,
    )
    return f"scrypt$1${salt.hex()}${digest.hex()}"


def verify_pin(pin: str, stored_hash: str) -> bool:
    if not isinstance(stored_hash, str):
        return False

    parts = stored_hash.split("$")
    if len(parts) == 4 and parts[:2] == ["scrypt", "1"]:
        try:
            salt = bytes.fromhex(parts[2])
            expected = bytes.fromhex(parts[3])
        except ValueError:
            return False
        if len(salt) != _PIN_SALT_BYTES or len(expected) != _PIN_HASH_BYTES:
            return False
        actual = hashlib.scrypt(
            pin.strip().encode("utf-8"),
            salt=salt,
            n=_PIN_SCRYPT_N,
            r=_PIN_SCRYPT_R,
            p=_PIN_SCRYPT_P,
            dklen=_PIN_HASH_BYTES,
        )
        return hmac.compare_digest(actual, expected)

    if re.fullmatch(r"[0-9a-f]{64}", stored_hash):
        legacy = hashlib.sha256(f"defterdar_v2_{pin.strip()}".encode("utf-8")).hexdigest()
        return hmac.compare_digest(legacy, stored_hash)
    return False


def is_legacy_pin_hash(stored_hash: str) -> bool:
    return isinstance(stored_hash, str) and re.fullmatch(r"[0-9a-f]{64}", stored_hash) is not None


def ensure_defaults(data: Dict[str, Any]) -> Dict[str, Any]:
    settings = sanitize_settings({}, data.get("settings", {}))
    data["settings"] = settings

    if "users" not in settings or not settings["users"]:
        settings["users"] = [
            {
                "id": "user_1",
                "name": "Ben (1. Kullanıcı)",
                "role": "owner",
                "pin_hash": hash_pin("0000"),
                "color": "#3b82f6"
            },
            {
                "id": "user_2",
                "name": "Ortak Kişi (2. Kullanıcı)",
                "role": "partner",
                "pin_hash": hash_pin("1111"),
                "color": "#10b981",
                "enabled": False
            }
        ]

    data.setdefault("incomes", [])
    data.setdefault("bank_deductions", [])
    data.setdefault("receipts", [])
    data.setdefault("expenses", [])
    data.setdefault("credit_cards", [])
    data.setdefault("hand_debts", [])
    data.setdefault("archived_debt_payments", [])
    data.setdefault("aidat_ledger", [])
    data.setdefault("settlements", [])
    data.setdefault("custom_entries", [])
    data.setdefault("recurring", [])
    data.setdefault("budgets", {})

    cats = data.setdefault("categories", {})
    existing_exp = cats.setdefault("expenses", [])
    for c in DEFAULT_EXPENSE_CATEGORIES:
        if c not in existing_exp:
            existing_exp.append(c)
    default_incomes = [
        "Maaş (Net)",
        "Fazla Mesai / Nöbet",
        "Prim & İkramiye",
        "Yol / Yemek / Sosyal Yardım",
        "Ek İş / Freelance",
        "Kira / Yatırım Geliri",
        "Altın / Döviz Bozdurma",
        "İade / Cashback",
        "Alacak Tahsilatı",
        "Diğer Gelir",
    ]
    existing_inc = cats.setdefault("incomes", [])
    for ic in default_incomes:
        if ic not in existing_inc:
            existing_inc.append(ic)
    default_deds = [
        "Ek Hesap (KMH) Kesintisi / Faizi",
        "Banka Kesintisi / Masraf",
        "BES / Sigorta Kesintisi",
        "Kredi Taksit Kesintisi",
        "Otomatik Fatura Kesintisi",
        "Vergi / Harç / EFT Ücreti",
    ]
    existing_ded = cats.setdefault("bank_deductions", [])
    for dc in default_deds:
        if dc not in existing_ded:
            existing_ded.append(dc)
    cats.setdefault("hidden_categories", [])
    cats["groups"] = CATEGORY_GROUPS
    return data


def _has_owner(data: Dict[str, Any]) -> bool:
    return any(user.get("id") == "user_1" for user in data.get("settings", {}).get("users", []))


def _validate_ledger_shape(data: Any, *, require_owner: bool = False) -> Dict[str, Any]:
    if not isinstance(data, dict):
        raise ValueError("Defter verisi JSON nesnesi olmalıdır.")

    settings = data.get("settings", {})
    if not isinstance(settings, dict):
        raise ValueError("Defter ayarları geçersiz.")
    users = settings.get("users", [])
    if not isinstance(users, list) or any(
        not isinstance(user, dict)
        or not all(isinstance(user.get(key), str) and user[key] for key in ("id", "name", "pin_hash"))
        for user in users
    ):
        raise ValueError("Defter kullanıcı listesi geçersiz.")
    if require_owner and not _has_owner(data):
        raise ValueError("Yedekte PIN bilgisi olan birinci kullanıcı bulunamadı.")

    for key in (
        "incomes", "bank_deductions", "receipts", "expenses", "credit_cards",
        "hand_debts", "archived_debt_payments", "aidat_ledger", "settlements",
        "custom_entries", "recurring",
    ):
        if key in data and (
            not isinstance(data[key], list)
            or any(not isinstance(item, dict) for item in data[key])
        ):
            raise ValueError(f"Defter alanı geçersiz: {key}.")
    for key in ("categories", "budgets"):
        if key in data and not isinstance(data[key], dict):
            raise ValueError(f"Defter alanı geçersiz: {key}.")
    categories = data.get("categories", {})
    for key in ("expenses", "incomes", "bank_deductions", "hidden_categories"):
        if key in categories and not isinstance(categories[key], list):
            raise ValueError(f"Defter kategori alanı geçersiz: {key}.")
    return data


def load_ledger() -> Dict[str, Any]:
    with _FILE_LOCK:
        if not DATA_FILE.exists():
            if list_ledger_backups():
                # Yedek varken boş defter açmak kaybı gizler ve sonraki yedekleri boş kayıtla ezer.
                raise LedgerCorruptError("Defter dosyası bulunamadı, ama geri yüklenebilir yedek var.")
            default_data = ensure_defaults({})
            _atomic_write_json(DATA_FILE, default_data)
            return default_data
        try:
            with open(DATA_FILE, "r", encoding="utf-8") as f:
                data = json.load(f)
            ledger = ensure_defaults(_validate_ledger_shape(data))
            normalize_ledger_dates(ledger)
            return ledger
        except (ValueError, RecursionError) as exc:
            raise LedgerCorruptError(
                "Defter dosyası bozuk veya beklenen veri yapısında değil."
            ) from exc


def _atomic_write_json(target_path: Path, payload: Dict[str, Any]) -> None:
    target_path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_path = tempfile.mkstemp(dir=str(target_path.parent), prefix=".tmp_", suffix=".json")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as tmp_file:
            json.dump(payload, tmp_file, ensure_ascii=False, indent=2)
            tmp_file.flush()
            os.fsync(tmp_file.fileno())
        os.replace(tmp_path, target_path)
    except Exception:
        if os.path.exists(tmp_path):
            os.remove(tmp_path)
        raise


def _atomic_write_bytes(target_path: Path, payload: bytes) -> None:
    target_path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_path = tempfile.mkstemp(dir=str(target_path.parent), prefix=".tmp_", suffix=".json")
    try:
        with os.fdopen(fd, "wb") as tmp_file:
            tmp_file.write(payload)
            tmp_file.flush()
            os.fsync(tmp_file.fileno())
        os.replace(tmp_path, target_path)
    except Exception:
        if os.path.exists(tmp_path):
            os.remove(tmp_path)
        raise


def _read_backup(backup_name: str, *, require_owner: bool = True) -> Dict[str, Any]:
    """Yedeği oku, doğrula ve varsayılanlarla tamamla; geri yüklenemeyecek her yedek InvalidLedgerBackupError verir."""
    if not re.fullmatch(r"defterdar_\d{4}-\d{2}-\d{2}\.json", backup_name):
        raise InvalidLedgerBackupError("Geçersiz yedek dosyası.")
    backup_file = BACKUPS_DIR / backup_name
    if backup_file.is_symlink():
        raise InvalidLedgerBackupError("Geçersiz yedek dosyası.")
    try:
        with open(backup_file, "r", encoding="utf-8") as backup:
            snapshot = _validate_ledger_shape(json.load(backup), require_owner=require_owner)
        ensure_defaults(snapshot)
        normalize_ledger_dates(snapshot)
        # Okunabilen ama geri yazılamayan (aşırı iç içe) yedeği de burada ele.
        json.dumps(snapshot, ensure_ascii=False, indent=2)
        return snapshot
    except FileNotFoundError as exc:
        raise InvalidLedgerBackupError("Seçilen yedek bulunamadı.") from exc
    except (ValueError, RecursionError) as exc:
        raise InvalidLedgerBackupError("Seçilen yedek geçersiz veya bozuk.") from exc


def _corrupt_copy_path() -> Path:
    return BACKUPS_DIR / f"defterdar_corrupt_{datetime.now().strftime('%Y%m%d%H%M%S%f')}.json"


def _ensure_daily_backup(*, require_owner: bool) -> None:
    """Günün ilk yedeğini yaz; bugünkü yedek geri yüklenemiyorsa kenara alıp yenisini yaz."""
    backup_file = BACKUPS_DIR / f"defterdar_{datetime.now().strftime('%Y-%m-%d')}.json"
    if backup_file.exists():
        try:
            _read_backup(backup_file.name, require_owner=require_owner)
            return
        except InvalidLedgerBackupError:
            os.replace(backup_file, _corrupt_copy_path())
    _atomic_write_bytes(backup_file, DATA_FILE.read_bytes())


def save_ledger(data: Dict[str, Any]) -> None:
    with _FILE_LOCK:
        # Daily automatic backup snapshot before overwriting (if enabled)
        auto_backup = bool(data.get("settings", {}).get("auto_daily_backup", True))
        if auto_backup and DATA_FILE.exists():
            try:
                # Defterin kendisi sahipsizse yedeği yenilemek onu geri yüklenebilir yapmaz.
                _ensure_daily_backup(require_owner=_has_owner(data))
            except OSError as exc:
                raise LedgerBackupError(
                    "Günlük defter yedeği oluşturulamadı; mevcut defter değiştirilmedi."
                ) from exc
        _atomic_write_json(DATA_FILE, data)


def list_ledger_backups() -> list[str]:
    """Yalnız geri yüklenebilir yedekler, yeniden eskiye."""
    names = []
    with _FILE_LOCK:
        for path in sorted(BACKUPS_DIR.glob("defterdar_*.json"), reverse=True):
            try:
                _read_backup(path.name)
            except (InvalidLedgerBackupError, OSError):
                continue
            names.append(path.name)
    return names


def restore_ledger_backup(backup_name: str, owner_pin: str) -> Dict[str, Any]:
    with _FILE_LOCK:
        try:
            load_ledger()
        except LedgerCorruptError:
            pass
        else:
            raise LedgerRestoreError("Defter geçerli; yedekten geri yükleme yapılmadı.")

        try:
            snapshot = _read_backup(backup_name)
        except OSError as exc:
            raise LedgerRestoreError("Seçilen yedek okunamadı.") from exc

        owner = next(user for user in snapshot["settings"]["users"] if user.get("id") == "user_1")
        if not verify_pin(owner_pin, owner["pin_hash"]):
            raise InvalidRecoveryPinError("Yedek için hatalı PIN.")

        try:
            BACKUPS_DIR.mkdir(parents=True, exist_ok=True)
            if DATA_FILE.exists():
                _atomic_write_bytes(_corrupt_copy_path(), DATA_FILE.read_bytes())
            _atomic_write_json(DATA_FILE, snapshot)
        except OSError as exc:
            raise LedgerRestoreError(
                "Geri yükleme tamamlanamadı; bozuk defter dosyası korundu."
            ) from exc
        return snapshot


def _read_closing(path: Path) -> Dict[str, Any] | None:
    """Kapanışı oku; okunamıyorsa kenara alıp None döndür (dönem defterden yeniden hesaplanır)."""
    try:
        with open(path, "r", encoding="utf-8") as f:
            closing = json.load(f)
        if not isinstance(closing, dict):
            raise ValueError("Kapanış JSON nesnesi değil.")
        return closing
    except (ValueError, RecursionError):
        logging.getLogger(__name__).exception("Kapanış dosyası okunamadı, kenara alınıyor: %s", path.name)
        os.replace(path, path.with_name(f"{path.name}.corrupt"))
        return None


def save_closing_snapshot(cycle_end: str, snapshot: Dict[str, Any], reseal: bool = False) -> None:
    with _FILE_LOCK:
        closing_file = CLOSINGS_DIR / f"closing_{cycle_end}.json"
        previous = _read_closing(closing_file) if closing_file.exists() else None
        if previous is not None:
            if not reseal:
                return
            metadata = {"status", "revision", "revised_at"}
            previous_data = {k: v for k, v in previous.items() if k not in metadata}
            updated_data = {k: v for k, v in snapshot.items() if k not in metadata}
            if previous_data == updated_data:
                return
            snapshot = dict(snapshot)
            snapshot["status"] = "sealed"
            snapshot["revision"] = int(previous.get("revision", 1)) + 1
            snapshot["revised_at"] = datetime.now().isoformat()
        else:
            snapshot = dict(snapshot)
            snapshot.setdefault("status", "sealed")
            snapshot.setdefault("revision", 1)
        _atomic_write_json(closing_file, snapshot)


def load_all_closings() -> list[Dict[str, Any]]:
    closings = []
    with _FILE_LOCK:
        if CLOSINGS_DIR.exists():
            for p in sorted(CLOSINGS_DIR.glob("closing_*.json"), reverse=True):
                try:
                    closing = _read_closing(p)
                except OSError:
                    logging.getLogger(__name__).exception("Kapanış dosyası okunamadı: %s", p.name)
                    continue
                if closing is not None:
                    closings.append(closing)
    return closings
