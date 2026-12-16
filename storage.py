import hashlib
import hmac
import json
import os
import re
import secrets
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


def load_ledger() -> Dict[str, Any]:
    with _FILE_LOCK:
        if not DATA_FILE.exists():
            default_data = ensure_defaults({})
            _atomic_write_json(DATA_FILE, default_data)
            return default_data
        with open(DATA_FILE, "r", encoding="utf-8") as f:
            data = json.load(f)
        return ensure_defaults(data)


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
                    backup_file.write_bytes(DATA_FILE.read_bytes())
                except Exception:
                    pass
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
