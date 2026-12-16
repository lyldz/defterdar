import hashlib
import json
import os
import re
import tempfile
import threading
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, Iterator

from rules import CATEGORY_GROUPS, DEFAULT_EXPENSE_CATEGORIES
from settings_schema import sanitize_settings

BASE_DIR = Path(__file__).resolve().parent
DATA_FILE = BASE_DIR / "data" / "defterdar.json"
BACKUPS_DIR = BASE_DIR / "data" / "backups"
CLOSINGS_DIR = BASE_DIR / "data" / "closings"
UPLOADS_DIR = BASE_DIR / "uploads"

for _d in (DATA_FILE.parent, BACKUPS_DIR, CLOSINGS_DIR, UPLOADS_DIR):
    _d.mkdir(parents=True, exist_ok=True)

_FILE_LOCK = threading.RLock()


class LedgerCorruptionError(Exception):
    """Raised when the primary ledger or a backup cannot be safely loaded."""


class InvalidLedgerBackupError(Exception):
    """Raised when a requested recovery backup is missing or invalid."""


class LedgerBackupError(Exception):
    """Raised when a required ledger backup cannot be written."""


@contextmanager
def ledger_lock() -> Iterator[None]:
    """Acquire the shared reentrant ledger lock across read-modify-write cycles."""
    with _FILE_LOCK:
        yield


def hash_pin(pin: str) -> str:
    return hashlib.sha256(f"defterdar_v2_{pin.strip()}".encode("utf-8")).hexdigest()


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


def _validate_ledger(data: Any) -> Dict[str, Any]:
    if not isinstance(data, dict):
        raise ValueError("Defter kök verisi bir JSON nesnesi olmalıdır.")

    list_fields = (
        "incomes", "bank_deductions", "receipts", "expenses", "credit_cards",
        "hand_debts", "archived_debt_payments", "aidat_ledger", "settlements",
        "custom_entries", "recurring",
    )
    for field in list_fields:
        if field in data and (
            not isinstance(data[field], list)
            or any(not isinstance(item, dict) for item in data[field])
        ):
            raise ValueError(f"{field} alanı kayıt listesi olmalıdır.")

    if "settings" in data and not isinstance(data["settings"], dict):
        raise ValueError("settings alanı bir nesne olmalıdır.")
    if "budgets" in data and not isinstance(data["budgets"], dict):
        raise ValueError("budgets alanı bir nesne olmalıdır.")
    if "categories" in data:
        categories = data["categories"]
        if not isinstance(categories, dict):
            raise ValueError("categories alanı bir nesne olmalıdır.")
        for field in ("expenses", "incomes", "bank_deductions", "hidden_categories"):
            if field in categories and (
                not isinstance(categories[field], list)
                or any(not isinstance(item, str) for item in categories[field])
            ):
                raise ValueError(f"categories.{field} alanı metin listesi olmalıdır.")
    settings = data.get("settings", {})
    if "users" in settings:
        users = settings["users"]
        if not isinstance(users, list) or any(
            not isinstance(user, dict)
            or not all(isinstance(user.get(field), str) for field in ("id", "name", "role", "pin_hash"))
            or not re.fullmatch(r"[0-9a-f]{64}", user.get("pin_hash", ""))
            for user in users
        ):
            raise ValueError("settings.users alanı geçerli kullanıcı kayıtları içermelidir.")
    return data


def _read_ledger_file(path: Path) -> Dict[str, Any]:
    try:
        with open(path, "r", encoding="utf-8") as file:
            data = json.load(file)
    except (json.JSONDecodeError, UnicodeDecodeError, RecursionError) as exc:
        raise LedgerCorruptionError("Defter dosyası geçerli JSON içermiyor.") from exc
    try:
        return _validate_ledger(data)
    except ValueError as exc:
        raise LedgerCorruptionError(f"Defter dosyasının yapısı geçersiz: {exc}") from exc


def load_ledger() -> Dict[str, Any]:
    with _FILE_LOCK:
        if not DATA_FILE.exists():
            default_data = ensure_defaults({})
            _atomic_write_json(DATA_FILE, default_data)
            return default_data
        return ensure_defaults(_read_ledger_file(DATA_FILE))


def load_backup(backup_name: str) -> Dict[str, Any]:
    if not re.fullmatch(r"defterdar_\d{4}-\d{2}-\d{2}\.json", backup_name):
        raise InvalidLedgerBackupError("Geçersiz yedek dosyası adı.")
    backup_path = next(
        (path for path in BACKUPS_DIR.glob("defterdar_*.json") if path.name == backup_name),
        None,
    )
    if backup_path is None or backup_path.resolve().parent != BACKUPS_DIR.resolve():
        raise InvalidLedgerBackupError("Seçilen yedek dosyası bulunamadı.")
    try:
        return ensure_defaults(_read_ledger_file(backup_path))
    except FileNotFoundError as exc:
        raise InvalidLedgerBackupError("Seçilen yedek dosyası bulunamadı.") from exc
    except LedgerCorruptionError as exc:
        raise InvalidLedgerBackupError("Seçilen yedek geçersiz veya bozuk.") from exc
    except OSError as exc:
        raise LedgerBackupError("Seçilen yedek okunamadı.") from exc


def list_valid_backups() -> list[str]:
    if not BACKUPS_DIR.exists():
        return []
    valid_backups = []
    for backup_path in sorted(BACKUPS_DIR.glob("defterdar_*.json"), reverse=True):
        if not re.fullmatch(r"defterdar_\d{4}-\d{2}-\d{2}\.json", backup_path.name):
            continue
        try:
            _read_ledger_file(backup_path)
        except LedgerCorruptionError:
            continue
        valid_backups.append(backup_path.name)
    return valid_backups


def get_ledger_recovery_status() -> Dict[str, Any]:
    backups = list_valid_backups()
    if not DATA_FILE.exists():
        return {"status": "missing", "backups": backups}
    try:
        _read_ledger_file(DATA_FILE)
    except LedgerCorruptionError:
        return {
            "status": "corrupt",
            "message": "Defter dosyası bozuk veya şema doğrulamasından geçemedi.",
            "backups": backups,
        }
    return {"status": "healthy", "backups": backups}


def restore_backup(backup_name: str) -> str | None:
    with _FILE_LOCK:
        restored_data = load_backup(backup_name)
        archived_name = None
        if DATA_FILE.exists():
            archived_name = f"defterdar_corrupt_{datetime.now().strftime('%Y%m%d%H%M%S%f')}.json"
            try:
                (BACKUPS_DIR / archived_name).write_bytes(DATA_FILE.read_bytes())
            except Exception as exc:
                raise LedgerBackupError("Bozuk defter dosyası arşivlenemedi; geri yükleme yapılmadı.") from exc
        _atomic_write_json(DATA_FILE, restored_data)
        return archived_name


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


def save_ledger(data: Dict[str, Any]) -> None:
    with _FILE_LOCK:
        # Daily automatic backup snapshot before overwriting (if enabled)
        auto_backup = bool(data.get("settings", {}).get("auto_daily_backup", True))
        if auto_backup:
            today_tag = datetime.now().strftime("%Y-%m-%d")
            backup_file = BACKUPS_DIR / f"defterdar_{today_tag}.json"
            if DATA_FILE.exists() and not backup_file.exists():
                try:
                    backup_file.parent.mkdir(parents=True, exist_ok=True)
                    backup_file.write_bytes(DATA_FILE.read_bytes())
                except Exception as exc:
                    raise LedgerBackupError(
                        "Günlük yedek yazılamadı; defter kaydedilmedi."
                    ) from exc
            elif DATA_FILE.exists():
                try:
                    _read_ledger_file(backup_file)
                except (LedgerCorruptionError, OSError) as exc:
                    raise LedgerBackupError(
                        "Günlük yedek geçersiz; defter kaydedilmedi."
                    ) from exc
        _atomic_write_json(DATA_FILE, data)


def save_closing_snapshot(cycle_end: str, snapshot: Dict[str, Any]) -> None:
    with _FILE_LOCK:
        closing_file = CLOSINGS_DIR / f"closing_{cycle_end}.json"
        if not closing_file.exists():
            _atomic_write_json(closing_file, snapshot)


def load_all_closings() -> list[Dict[str, Any]]:
    closings = []
    with _FILE_LOCK:
        if CLOSINGS_DIR.exists():
            for p in sorted(CLOSINGS_DIR.glob("closing_*.json"), reverse=True):
                try:
                    with open(p, "r", encoding="utf-8") as f:
                        closings.append(json.load(f))
                except Exception:
                    pass
    return closings
