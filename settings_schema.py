"""Centralized settings schema, validation, JSON backup/restore, and reset for Defterdar."""

from __future__ import annotations

import copy
import json
import math
from datetime import datetime
from typing import Any, Dict, Tuple

ALLOWED_CURRENCIES = {"TRY", "USD", "EUR"}
ALLOWED_SCOPES = {"ortak", "sahsi"}
ALLOWED_PAYMENT_METHODS = {"Kredi Kartı", "Nakit / Banka Hesabı"}
ALLOWED_CHART_RANGES = {"daily", "weekly", "monthly"}

DEFAULT_SETTINGS: Dict[str, Any] = {
    "app_name": "Defterdar",
    "currency": "TRY",
    "opening_balance": 0.0,
    "monthly_aidat_amount": 500.0,
    "privacy_mode_default": False,
    "auto_lock_minutes": 3,
    "lock_enabled": True,
    # Yeni dinamik ayarlar ve aç/kapa anahtarları
    "cycle_start_day": 15,
    "auto_daily_backup": True,
    "auto_closing_snapshot": True,
    "show_morning_closing_banner": True,
    "enforce_special_rules": True,
    "default_expense_scope": "ortak",
    "default_payment_method": "Kredi Kartı",
    "session_max_age_days": 7,
    "ocr_auto_crop": True,
    "ocr_auto_rotate": True,
    "ocr_target_short_edge": 1200,
    "default_chart_range": "daily",
    "toast_duration_ms": 3800,
    "confirm_before_delete": True,
}

# Keys that belong to non-user scalar configuration (safe to export/import/reset)
CONFIG_KEYS = tuple(DEFAULT_SETTINGS.keys())


def _to_bool(val: Any, default: bool) -> bool:
    if isinstance(val, bool):
        return val
    if isinstance(val, str):
        low = val.strip().lower()
        if low in ("true", "1", "yes", "evet", "on"):
            return True
        if low in ("false", "0", "no", "hayir", "off"):
            return False
    return default


def _to_int(val: Any, lo: int, hi: int, default: int) -> int:
    if isinstance(val, bool) or val is None or val == "":
        return default
    try:
        f = float(val)
        if not math.isfinite(f):
            return default
        return max(lo, min(hi, int(round(f))))
    except (TypeError, ValueError):
        return default


def _to_float(val: Any, lo: float, hi: float, default: float) -> float:
    if isinstance(val, bool) or val is None or val == "":
        return default
    try:
        f = float(val)
        if not math.isfinite(f):
            return default
        return round(max(lo, min(hi, f)), 2)
    except (TypeError, ValueError):
        return default


def sanitize_settings(raw: Dict[str, Any] | None, existing: Dict[str, Any] | None = None) -> Dict[str, Any]:
    """Merges and validates all scalar settings while preserving users and gold_prices."""
    base = copy.deepcopy(existing) if isinstance(existing, dict) else {}
    src = raw if isinstance(raw, dict) else {}
    merged = {**DEFAULT_SETTINGS, **base, **src}

    app_name = str(merged.get("app_name") or "").strip()[:48] or DEFAULT_SETTINGS["app_name"]
    currency = str(merged.get("currency") or "TRY").strip().upper()
    if currency not in ALLOWED_CURRENCIES:
        currency = DEFAULT_SETTINGS["currency"]

    scope = str(merged.get("default_expense_scope") or "ortak").strip().lower()
    if scope not in ALLOWED_SCOPES:
        scope = DEFAULT_SETTINGS["default_expense_scope"]

    pay_method = str(merged.get("default_payment_method") or "Kredi Kartı").strip()
    if pay_method not in ALLOWED_PAYMENT_METHODS:
        pay_method = DEFAULT_SETTINGS["default_payment_method"]

    chart_range = str(merged.get("default_chart_range") or "daily").strip().lower()
    if chart_range not in ALLOWED_CHART_RANGES:
        chart_range = DEFAULT_SETTINGS["default_chart_range"]

    out = dict(base)
    out.update({
        "app_name": app_name,
        "currency": currency,
        "opening_balance": _to_float(merged.get("opening_balance"), -100_000_000.0, 100_000_000.0, 0.0),
        "monthly_aidat_amount": _to_float(merged.get("monthly_aidat_amount"), 0.0, 1_000_000.0, 500.0),
        "privacy_mode_default": _to_bool(merged.get("privacy_mode_default"), False),
        "auto_lock_minutes": _to_int(merged.get("auto_lock_minutes"), 1, 60, 3),
        "lock_enabled": _to_bool(merged.get("lock_enabled"), True),
        "cycle_start_day": _to_int(merged.get("cycle_start_day"), 1, 31, 15),
        "auto_daily_backup": _to_bool(merged.get("auto_daily_backup"), True),
        "auto_closing_snapshot": _to_bool(merged.get("auto_closing_snapshot"), True),
        "show_morning_closing_banner": _to_bool(merged.get("show_morning_closing_banner"), True),
        "enforce_special_rules": _to_bool(merged.get("enforce_special_rules"), True),
        "default_expense_scope": scope,
        "default_payment_method": pay_method,
        "session_max_age_days": _to_int(merged.get("session_max_age_days"), 1, 30, 7),
        "ocr_auto_crop": _to_bool(merged.get("ocr_auto_crop"), True),
        "ocr_auto_rotate": _to_bool(merged.get("ocr_auto_rotate"), True),
        "ocr_target_short_edge": _to_int(merged.get("ocr_target_short_edge"), 600, 1600, 1200),
        "default_chart_range": chart_range,
        "toast_duration_ms": _to_int(merged.get("toast_duration_ms"), 1500, 8000, 3800),
        "confirm_before_delete": _to_bool(merged.get("confirm_before_delete"), True),
    })
    return out


def reset_scalar_settings(existing: Dict[str, Any]) -> Dict[str, Any]:
    """Resets all scalar settings to defaults while preserving users (and PINs) and gold_prices."""
    preserved = {}
    if "users" in existing:
        preserved["users"] = copy.deepcopy(existing["users"])
    if "gold_prices" in existing:
        preserved["gold_prices"] = copy.deepcopy(existing["gold_prices"])
    return sanitize_settings(DEFAULT_SETTINGS, preserved)


def export_settings_json(settings: Dict[str, Any]) -> str:
    """Exports sanitized scalar settings + gold_prices (never PIN hashes) as JSON."""
    clean = sanitize_settings({}, settings)
    payload: Dict[str, Any] = {
        "format": "defterdar-settings",
        "version": 1,
        "exported_at": datetime.now().isoformat(),
        "settings": {k: clean[k] for k in CONFIG_KEYS},
    }
    if isinstance(settings.get("gold_prices"), dict):
        payload["gold_prices"] = copy.deepcopy(settings["gold_prices"])
    return json.dumps(payload, ensure_ascii=False, indent=2)


def parse_settings_json(raw_text: str, existing: Dict[str, Any]) -> Tuple[Dict[str, Any] | None, str]:
    """Parses and validates an imported settings JSON string."""
    try:
        obj = json.loads(raw_text)
    except Exception:
        return None, "Geçersiz JSON formatı."
    if not isinstance(obj, dict):
        return None, "Ayar verisi JSON nesnesi olmalıdır."
    if obj.get("format") and obj.get("format") != "defterdar-settings":
        return None, "Bu dosya Defterdar ayar yedeği değil."
    raw_settings = obj.get("settings") if isinstance(obj.get("settings"), dict) else obj
    filtered = {k: raw_settings[k] for k in CONFIG_KEYS if k in raw_settings}
    updated = sanitize_settings(filtered, existing)
    if isinstance(obj.get("gold_prices"), dict):
        gp = copy.deepcopy(existing.get("gold_prices", {}))
        for k in ("gram_24", "gram_22", "ceyrek", "yarim", "tam", "cumhuriyet", "usd", "eur"):
            if k in obj["gold_prices"]:
                gp[k] = _to_float(obj["gold_prices"][k], 0.0, 10_000_000.0, float(gp.get(k, 0.0)))
        updated["gold_prices"] = gp
    return updated, ""
