import hashlib
import json
import os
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


def save_closing_snapshot(cycle_end: str, snapshot: Dict[str, Any], reseal: bool = False) -> None:
    with _FILE_LOCK:
        closing_file = CLOSINGS_DIR / f"closing_{cycle_end}.json"
        if closing_file.exists():
            if not reseal:
                return
            with open(closing_file, "r", encoding="utf-8") as f:
                previous = json.load(f)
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
                    with open(p, "r", encoding="utf-8") as f:
                        closings.append(json.load(f))
                except Exception:
                    pass
    return closings
