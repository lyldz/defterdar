import copy
import logging
from datetime import datetime, timedelta
from typing import Any, Dict, List, Optional, Tuple

from rules import (
    normalize_ledger_dates,
    CATEGORY_GROUPS,
    enforce_bill_and_special_rules,
    is_bill_expense,
    is_cash_or_debit_payment,
    normalize_merchant_tag,
)
from storage import load_all_closings, save_closing_snapshot

TURKISH_MONTHS = {
    "01": "Ocak", "02": "Şubat", "03": "Mart", "04": "Nisan",
    "05": "Mayıs", "06": "Haziran", "07": "Temmuz", "08": "Ağustos",
    "09": "Eylül", "10": "Ekim", "11": "Kasım", "12": "Aralık"
}


def format_month_label(ym: str) -> str:
    parts = ym.split("-")
    if len(parts) == 2:
        return f"{TURKISH_MONTHS.get(parts[1], parts[1])} {parts[0]}"
    return ym


def get_15_to_14_cycle(ref_date: Optional[datetime] = None, cycle_start_day: int = 15) -> Tuple[str, str, str]:
    """
    Returns (start_date_iso, end_date_iso, label) for the configured accounting cycle.
    Supports cycle_start_day 1..31; short months (28/29/30 days) automatically clamp to the
    last day of the month and end_date is always (next_cycle_start - 1 day) with zero gaps.
    """
    import calendar
    from datetime import date

    start_day = max(1, min(31, int(cycle_start_day or 15)))
    now = ref_date or datetime.now()
    ref_d = date(now.year, now.month, now.day)

    def _clamped_start(y: int, m: int) -> date:
        last_dom = calendar.monthrange(y, m)[1]
        return date(y, m, min(start_day, last_dom))

    cur_month_start = _clamped_start(ref_d.year, ref_d.month)
    if ref_d >= cur_month_start:
        start_d = cur_month_start
        next_y, next_m = (ref_d.year + 1, 1) if ref_d.month == 12 else (ref_d.year, ref_d.month + 1)
        next_start = _clamped_start(next_y, next_m)
    else:
        prev_y, prev_m = (ref_d.year - 1, 12) if ref_d.month == 1 else (ref_d.year, ref_d.month - 1)
        start_d = _clamped_start(prev_y, prev_m)
        next_start = cur_month_start

    end_d = next_start - timedelta(days=1)
    start_iso = start_d.strftime("%Y-%m-%d")
    end_iso = end_d.strftime("%Y-%m-%d")
    label = f"{start_d.strftime('%d.%m.%Y')} – {end_d.strftime('%d.%m.%Y')}"
    return start_iso, end_iso, label


def get_previous_cycle(start_iso: str, cycle_start_day: int = 15) -> Tuple[str, str, str]:
    dt = datetime.strptime(start_iso, "%Y-%m-%d") - timedelta(days=1)
    return get_15_to_14_cycle(dt, cycle_start_day=cycle_start_day)


def is_shared_visible_expense(expense: Dict[str, Any]) -> bool:
    """Returns True only if an expense is strictly shared ('ortak') and not Vodafone/Taş Ocağı."""
    if not isinstance(expense, dict):
        return False
    if expense.get("expense_scope") != "ortak":
        return False
    if expense.get("is_tas_ocagi") or expense.get("bill_subtype") == "vodafone_sahsi":
        return False
    checked = enforce_bill_and_special_rules(copy.deepcopy(expense))
    if checked.get("expense_scope") != "ortak":
        return False
    if checked.get("is_tas_ocagi") or checked.get("bill_subtype") == "vodafone_sahsi":
        return False
    return True


def list_available_cycles(
    ledger: Dict[str, Any],
    ref_now: Optional[datetime] = None,
    expenses_override: Optional[List[Dict[str, Any]]] = None,
) -> List[Dict[str, str]]:
    now = ref_now or datetime.now()
    c_day = int(ledger.get("settings", {}).get("cycle_start_day", 15) or 15)
    cur_s, cur_e, cur_l = get_15_to_14_cycle(now, cycle_start_day=c_day)
    cycles_map: Dict[str, Dict[str, str]] = {
        cur_s: {"start": cur_s, "end": cur_e, "label": cur_l, "is_current": True}
    }
    prev_s, prev_e, prev_l = get_previous_cycle(cur_s, cycle_start_day=c_day)
    cycles_map.setdefault(prev_s, {"start": prev_s, "end": prev_e, "label": prev_l, "is_current": False})

    source_expenses = expenses_override if expenses_override is not None else ledger.get("expenses", [])
    dated_items = list(source_expenses)
    if expenses_override is None:
        dated_items += ledger.get("incomes", []) + ledger.get("bank_deductions", [])
    for e in dated_items:
        dt_str = e.get("date", "")
        if len(dt_str) == 10:
            try:
                cs, ce, cl = get_15_to_14_cycle(datetime.strptime(dt_str, "%Y-%m-%d"), cycle_start_day=c_day)
                cycles_map.setdefault(cs, {"start": cs, "end": ce, "label": cl, "is_current": cs == cur_s})
            except ValueError:
                pass

    return sorted(cycles_map.values(), key=lambda x: x["start"], reverse=True)


def get_asset_rate(asset_type: str, prices: Dict[str, Any]) -> Optional[float]:
    """TL/birim kur. TRY için 1.0; altın/döviz için girilmemiş (yok, boş, 0 veya geçersiz) ise None.

    Kur yokken 1 TL/birim varsayılmaz; çağıran taraf uyarı verir veya işlemi reddeder.
    """
    if asset_type == "TRY":
        return 1.0
    try:
        rate = float((prices or {}).get(asset_type))
    except (TypeError, ValueError):
        return None
    return rate if rate > 0 else None


def compute_gold_or_fx_tl_value(asset_type: str, amount: float, prices: Dict[str, Any]) -> Optional[float]:
    """Borcun TL karşılığı; kur girilmemişse None (toplama katılmaz, uyarı çıkar)."""
    rate = get_asset_rate(asset_type, prices)
    if rate is None:
        return None
    return round(amount * rate, 2) if asset_type != "TRY" else round(amount, 2)


def compute_hand_debt_paid_tl(hd: Dict[str, Any]) -> float:
    """
    Returns the TL cash outflow already paid for a hand/gold/FX debt without estimating
    legacy non-TRY payments from current exchange rates (which would make wallet balance drift).
    """
    if not isinstance(hd, dict):
        return 0.0
    asset = hd.get("asset_type", "TRY")
    if asset == "TRY":
        try:
            return round(max(0.0, float(hd.get("paid_amount", 0) or 0)), 2)
        except (TypeError, ValueError):
            return 0.0

    paid_tl = 0.0
    for p in hd.get("payments", []) or []:
        if not isinstance(p, dict):
            continue
        raw_tl = p.get("tl_amount")
        if raw_tl is None:
            continue
        try:
            val = float(raw_tl)
        except (TypeError, ValueError):
            continue
        if val > 0:
            paid_tl += val

    if paid_tl == 0.0 and hd.get("paid_tl_amount") is not None:
        try:
            val = float(hd.get("paid_tl_amount") or 0)
            if val > 0:
                paid_tl = val
        except (TypeError, ValueError):
            pass

    return round(paid_tl, 2)


def _is_user_2_enabled(users: List[Dict[str, Any]]) -> bool:
    """Return True only when user_2 exists in settings.users and is explicitly enabled."""
    for u in users or []:
        if isinstance(u, dict) and u.get("id") == "user_2":
            return bool(u.get("enabled", False))
    return False


def _resolve_settlement_direction(settlement: Dict[str, Any]) -> Optional[Tuple[str, str]]:
    """
    Resolve (from_user, to_user) for a settlement record without mutating stored data.
    - Explicit valid opposite pair ("user_1", "user_2") or ("user_2", "user_1"): used as-is.
    - One side missing/blank and the other is "user_1" or "user_2": infer the opposite user.
    - Both sides missing/blank (legacy records without direction fields): default to ("user_2", "user_1").
    - Same user (self-transfer) or unrecognized user IDs: return None (ignored).
    """
    raw_from = settlement.get("from_user")
    raw_to = settlement.get("to_user")
    from_user = raw_from.strip() if isinstance(raw_from, str) else ""
    to_user = raw_to.strip() if isinstance(raw_to, str) else ""

    if not from_user and not to_user:
        return ("user_2", "user_1")
    if from_user in ("user_1", "user_2") and not to_user:
        return (from_user, "user_2" if from_user == "user_1" else "user_1")
    if not from_user and to_user in ("user_1", "user_2"):
        return ("user_2" if to_user == "user_1" else "user_1", to_user)
    if from_user in ("user_1", "user_2") and to_user in ("user_1", "user_2") and from_user != to_user:
        return (from_user, to_user)
    return None


def dated_cash_balance(
    expenses: List[Dict[str, Any]],
    incomes: List[Dict[str, Any]],
    bank_deductions: List[Dict[str, Any]],
    opening_balance: float,
    *,
    before: Optional[str] = None,
    through: Optional[str] = None,
) -> float:
    """Açılış + tarihli gelirler - tarihli çıkışlar (banka kesintisi, nakit/debit harcama).

    `before`: tarihi bu günden önce olanlar (devreden bakiye); `through`: bu gün dahil
    (dönem sonu bakiyesi). Tarihsiz çıkışlar (kart ödemesi, borç ödemesi) dahil değildir.
    """
    def _in(dt: str) -> bool:
        if before is not None:
            return dt < before
        if through is not None:
            return dt <= through
        return True

    total = float(opening_balance or 0.0)
    total += sum(float(i.get("amount", 0) or 0) for i in incomes if _in(i.get("date", "")))
    total -= sum(float(d.get("amount", 0) or 0) for d in bank_deductions if _in(d.get("date", "")))
    total -= sum(
        float(e.get("total_price", 0) or 0)
        for e in expenses
        if is_cash_or_debit_payment(e.get("payment_method", "Kredi Kartı")) and _in(e.get("date", ""))
    )
    return round(total, 2)


def _compute_cycle_stats(
    expenses: List[Dict[str, Any]],
    incomes: List[Dict[str, Any]],
    bank_deductions: List[Dict[str, Any]],
    credit_cards: List[Dict[str, Any]],
    hand_debts: List[Dict[str, Any]],
    settlements: List[Dict[str, Any]],
    users: List[Dict[str, Any]],
    cycle_start: str,
    cycle_end: str,
    cycle_label: str,
    opening_balance: float = 0.0,
) -> Dict[str, Any]:
    """Pure computation of a specific 15th-to-14th cycle (used both for live view and 14th/15th auto-closing)."""
    cycle_ortak = 0.0
    cycle_sahsi = 0.0
    cycle_total = 0.0
    cycle_cash_exp = 0.0
    cycle_card_exp = 0.0
    cycle_tas_ocagi = 0.0
    cycle_fatura = 0.0

    user_ortak_paid: Dict[str, float] = {u["id"]: 0.0 for u in users}

    for e in expenses:
        dt = e.get("date", "")
        if not (cycle_start <= dt <= cycle_end):
            continue
        amt = float(e.get("total_price") or 0)
        scope = e.get("expense_scope", "ortak")
        payer = e.get("paid_by", "user_1")
        if payer not in user_ortak_paid:
            # Eski kayıtlarda tanımsız "kim ödedi" değeri: hesaplaşmadan düşmesin, sahibine (1. kullanıcı) yazılır.
            payer = "user_1"

        cycle_total += amt
        if scope == "ortak":
            cycle_ortak += amt
            user_ortak_paid[payer] = round(user_ortak_paid.get(payer, 0.0) + amt, 2)
        else:
            cycle_sahsi += amt

        if is_cash_or_debit_payment(e.get("payment_method", "Kredi Kartı")):
            cycle_cash_exp += amt
        else:
            cycle_card_exp += amt

        if e.get("is_tas_ocagi"):
            cycle_tas_ocagi += amt
        if is_bill_expense(e):
            cycle_fatura += amt

    cycle_income = sum(float(i.get("amount") or 0) for i in incomes if cycle_start <= i.get("date", "") <= cycle_end)
    cycle_deductions = sum(float(d.get("amount") or 0) for d in bank_deductions if cycle_start <= d.get("date", "") <= cycle_end)

    # Settlement between User 1 & User 2 for this cycle
    user_2_enabled = _is_user_2_enabled(users)
    if not user_2_enabled:
        settlement_payload = {
            "enabled": False,
            "user_1_paid": 0.0,
            "user_2_paid": 0.0,
            "total_shared": 0.0,
            "per_person_share": 0.0,
            "settled_amount": 0.0,
            "user_2_to_user_1_settled": 0.0,
            "user_1_to_user_2_settled": 0.0,
            "net_balance": 0.0,
            "summary_text": "2. kullanıcı kapalı (Ortak paylaşım devre dışı)",
        }
    else:
        u1_paid = round(user_ortak_paid.get("user_1", 0.0), 2)
        u2_paid = round(user_ortak_paid.get("user_2", 0.0), 2)
        total_shared = round(u1_paid + u2_paid, 2)
        per_share = round(total_shared / 2.0, 2)

        settled_u2_to_u1 = 0.0
        settled_u1_to_u2 = 0.0
        for s in settlements:
            # Kayıt, içine düştüğü döneme sayılır: dönem başlangıç günü sonradan değişse de kaybolmaz.
            if not isinstance(s, dict) or not (cycle_start <= str(s.get("cycle_start") or "") <= cycle_end):
                continue
            amt = float(s.get("amount", 0) or 0)
            if amt == 0:
                continue
            direction = _resolve_settlement_direction(s)
            if direction == ("user_2", "user_1"):
                settled_u2_to_u1 += amt
            elif direction == ("user_1", "user_2"):
                settled_u1_to_u2 += amt

        settled_u2_to_u1 = round(settled_u2_to_u1, 2)
        settled_u1_to_u2 = round(settled_u1_to_u2, 2)
        # Positive settled_amount = net flow user_2 -> user_1; negative = net flow user_1 -> user_2.
        net_settled = round(settled_u2_to_u1 - settled_u1_to_u2, 2)
        diff = round((u1_paid - per_share) - net_settled, 2)
        if abs(diff) < 0.01:
            diff = 0.0
            settlement_text = "Ortak hesap denk (Mahsuplaşma yok)"
        elif diff > 0:
            settlement_text = f"2. Kullanıcı → 1. Kullanıcıya {diff:,.2f} ₺ ödemeli"
        else:
            settlement_text = f"1. Kullanıcı → 2. Kullanıcıya {abs(diff):,.2f} ₺ ödemeli"

        settlement_payload = {
            "enabled": True,
            "user_1_paid": u1_paid,
            "user_2_paid": u2_paid,
            "total_shared": total_shared,
            "per_person_share": per_share,
            "settled_amount": net_settled,
            "user_2_to_user_1_settled": settled_u2_to_u1,
            "user_1_to_user_2_settled": settled_u1_to_u2,
            "net_balance": diff,
            "summary_text": settlement_text,
        }

    return {
        "cycle_start": cycle_start,
        "cycle_end": cycle_end,
        "cycle_label": cycle_label,
        "carryover_balance": dated_cash_balance(
            expenses, incomes, bank_deductions, opening_balance, before=cycle_start
        ),
        "closing_balance": dated_cash_balance(
            expenses, incomes, bank_deductions, opening_balance, through=cycle_end
        ),
        "cycle_ortak_total": round(cycle_ortak, 2),
        "cycle_sahsi_total": round(cycle_sahsi, 2),
        "cycle_total": round(cycle_total, 2),
        "cycle_cash_expenses": round(cycle_cash_exp, 2),
        "cycle_card_expenses": round(cycle_card_exp, 2),
        "cycle_income": round(cycle_income, 2),
        "cycle_deductions": round(cycle_deductions, 2),
        "cycle_fatura_total": round(cycle_fatura, 2),
        "tas_ocagi_cycle_total": round(cycle_tas_ocagi, 2),
        "tas_ocagi_done_this_cycle": cycle_tas_ocagi > 0,
        "settlement": settlement_payload,
    }


def refresh_closing_snapshots(ledger: Dict[str, Any], affected_dates: List[str]) -> None:
    """Reseal closed cycles from the earliest affected date onwards.

    Sonraki dönemlerin toplamı değişmese de devreden ve dönem sonu bakiyesi değişir.
    """
    dates = [d for d in affected_dates if isinstance(d, str) and len(d) == 10]
    if not dates:
        return
    first_date = min(dates)

    normalize_ledger_dates(ledger)
    settings = ledger.get("settings", {})
    users = settings.get("users", [])
    enforce_rules = bool(settings.get("enforce_special_rules", True))
    expenses = [
        enforce_bill_and_special_rules(copy.deepcopy(e)) if enforce_rules else copy.deepcopy(e)
        for e in ledger.get("expenses", [])
    ]
    incomes = copy.deepcopy(ledger.get("incomes", []))
    deductions = copy.deepcopy(ledger.get("bank_deductions", []))
    cards = copy.deepcopy(ledger.get("credit_cards", []))
    hand_debts = copy.deepcopy(ledger.get("hand_debts", []))
    settlements = copy.deepcopy(ledger.get("settlements", []))

    for closing in load_all_closings():
        cycle_start = closing.get("cycle_start", "")
        cycle_end = closing.get("cycle_end", "")
        if not cycle_start or not cycle_end or cycle_end < first_date:
            continue
        revised = _compute_cycle_stats(
            expenses, incomes, deductions, cards, hand_debts, settlements, users,
            cycle_start, cycle_end, closing.get("cycle_label", ""),
            opening_balance=float(settings.get("opening_balance", 0.0) or 0.0),
        )
        revised["closed_at"] = closing.get("closed_at", "")
        save_closing_snapshot(cycle_end, revised, reseal=True)


def seal_missing_closings(ledger: Dict[str, Any], ref_now: Optional[datetime] = None) -> List[str]:
    """Bitmiş ama kapanış kaydı olmayan dönemleri kapat (ekran açılmasa da).

    Hareketi olan (harcama, gelir veya banka kesintisi) her geçmiş dönem için kayıt oluşturur;
    mevcut kayıtlara dokunmaz. Kapatılan dönemlerin bitiş tarihlerini döndürür.
    """
    settings = ledger.get("settings", {})
    if not bool(settings.get("auto_closing_snapshot", True)):
        return []
    normalize_ledger_dates(ledger)
    now = ref_now or datetime.now()
    c_day = int(settings.get("cycle_start_day", 15) or 15)
    cur_start, _, _ = get_15_to_14_cycle(now, cycle_start_day=c_day)

    existing = {c.get("cycle_end") for c in load_all_closings()}
    missing = [
        c for c in list_available_cycles(ledger, now)
        if c["end"] < cur_start and c["end"] not in existing
    ]
    if not missing:
        return []

    users = settings.get("users", [])
    enforce_rules = bool(settings.get("enforce_special_rules", True))
    expenses = [
        enforce_bill_and_special_rules(copy.deepcopy(e)) if enforce_rules else copy.deepcopy(e)
        for e in ledger.get("expenses", [])
    ]
    incomes = copy.deepcopy(ledger.get("incomes", []))
    deductions = copy.deepcopy(ledger.get("bank_deductions", []))
    cards = copy.deepcopy(ledger.get("credit_cards", []))
    hand_debts = copy.deepcopy(ledger.get("hand_debts", []))
    settlements = copy.deepcopy(ledger.get("settlements", []))
    opening = float(settings.get("opening_balance", 0.0) or 0.0)

    sealed: List[str] = []
    for cyc in missing:
        stats = _compute_cycle_stats(
            expenses, incomes, deductions, cards, hand_debts, settlements, users,
            cyc["start"], cyc["end"], cyc["label"], opening_balance=opening,
        )
        if not (stats["cycle_total"] > 0 or stats["cycle_income"] > 0 or stats["cycle_deductions"] > 0):
            continue
        next_day = (datetime.strptime(cyc["end"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
        stats["closed_at"] = f"{next_day}T00:05:00"
        save_closing_snapshot(cyc["end"], stats)
        sealed.append(cyc["end"])
    return sealed


def compute_summary(
    ledger: Dict[str, Any],
    selected_cycle_start: Optional[str] = None,
    viewer_user_id: str = "user_1",
) -> Tuple[Dict[str, Any], Dict[str, Any]]:
    """
    Computes complete dashboard summary & privacy-filtered ledger view in a single clean pass.
    Also checks and seals the previous 14th/15th month-end closing automatically.
    """
    now = datetime.now()
    today_str = now.strftime("%Y-%m-%d")
    week_start_str = (now - timedelta(days=6)).strftime("%Y-%m-%d")  # bugün dahil son 7 gün
    month_prefix = now.strftime("%Y-%m")

    settings = ledger.get("settings", {})
    is_restricted = viewer_user_id != "user_1"
    c_day = int(settings.get("cycle_start_day", 15) or 15)
    cur_start, cur_end, cur_label = get_15_to_14_cycle(now, cycle_start_day=c_day)

    prices = settings.get("gold_prices", {})
    normalize_ledger_dates(ledger)
    users = settings.get("users", [])
    opening_balance = 0.0 if is_restricted else float(settings.get("opening_balance", 0.0))
    enforce_rules = bool(settings.get("enforce_special_rules", True))

    raw_expenses = [
        enforce_bill_and_special_rules(copy.deepcopy(e)) if enforce_rules else copy.deepcopy(e)
        for e in ledger.get("expenses", [])
    ]
    raw_incomes = copy.deepcopy(ledger.get("incomes", []))
    raw_deductions = copy.deepcopy(ledger.get("bank_deductions", []))
    raw_cards = copy.deepcopy(ledger.get("credit_cards", []))
    raw_hand_debts = copy.deepcopy(ledger.get("hand_debts", []))
    raw_aidat = copy.deepcopy(ledger.get("aidat_ledger", []))
    raw_settlements = copy.deepcopy(ledger.get("settlements", []))

    # Privacy isolation: non-owner viewers only see strictly shared ('ortak') expenses
    if is_restricted:
        visible_expenses = []
        for e in raw_expenses:
            if is_shared_visible_expense(e):
                e["card_id"] = ""
                visible_expenses.append(e)
        visible_incomes = []
        visible_deductions = []
        visible_cards = []
        visible_hand_debts = []
        available_cycles = list_available_cycles(ledger, now, expenses_override=visible_expenses)
    else:
        visible_expenses = raw_expenses
        visible_incomes = raw_incomes
        visible_deductions = raw_deductions
        visible_cards = raw_cards
        visible_hand_debts = raw_hand_debts
        available_cycles = list_available_cycles(ledger, now)

    if selected_cycle_start:
        matched = next((c for c in available_cycles if c["start"] == selected_cycle_start), None)
        if matched:
            cycle_start, cycle_end, cycle_label = matched["start"], matched["end"], matched["label"]
        else:
            cycle_start, cycle_end, cycle_label = cur_start, cur_end, cur_label
    else:
        cycle_start, cycle_end, cycle_label = cur_start, cur_end, cur_label

    # Auto-seal previous cycle on/after cycle_start_day (only for owner; restricted viewers get shared-only stats)
    prev_s, prev_e, prev_l = get_previous_cycle(cur_start, cycle_start_day=c_day)
    if is_restricted:
        prev_closing_stats = _compute_cycle_stats(
            visible_expenses, [], [], [], [],
            raw_settlements, users, prev_s, prev_e, prev_l
        )
        prev_closing_stats["closed_at"] = f"{cur_start}T00:05:00"
    else:
        prev_closing_stats = _compute_cycle_stats(
            raw_expenses, raw_incomes, raw_deductions, raw_cards, raw_hand_debts,
            raw_settlements, users, prev_s, prev_e, prev_l,
            opening_balance=opening_balance,
        )
        prev_closing_stats["closed_at"] = f"{cur_start}T00:05:00"
        try:
            seal_missing_closings(ledger, now)
        except OSError:
            # Kapanış dosyası yazılamadı (ör. disk dolu); defter yine de görüntülensin.
            logging.getLogger(__name__).exception("Eksik dönem kapanışları yazılamadı")

    # Current/selected cycle stats
    cycle_stats = _compute_cycle_stats(
        visible_expenses, visible_incomes, visible_deductions, visible_cards, visible_hand_debts,
        raw_settlements, users, cycle_start, cycle_end, cycle_label,
        opening_balance=opening_balance,
    )

    # Single pass over visible expenses
    total_expenses_all = 0.0
    daily_expenses = 0.0
    weekly_expenses = 0.0
    monthly_expenses = 0.0
    cash_debit_expenses_all = 0.0
    wallet_cash_expenses = 0.0
    credit_card_expenses_all = 0.0
    total_bag_count = 0
    total_bag_cost = 0.0

    by_category: Dict[str, float] = {}
    by_group: Dict[str, Dict[str, Any]] = {
        g["id"]: {
            "id": g["id"],
            "name": g["name"],
            "icon": g["icon"],
            "color": g["color"],
            "cycle_total": 0.0,
            "all_total": 0.0,
            "item_count": 0,
        }
        for g in CATEGORY_GROUPS
    }
    by_date: Dict[str, float] = {}
    by_date_groups: Dict[str, List[Dict[str, str]]] = {}
    category_usage_counts: Dict[str, int] = {
        c: 0 for c in ledger.get("categories", {}).get("expenses", [])
    }
    by_merchant_tag: Dict[str, Dict[str, Any]] = {}
    bills_by_month: Dict[str, Dict[str, Any]] = {}
    tas_ocagi_records: List[Dict[str, Any]] = []
    tas_ocagi_all_total = 0.0
    ev_bills_all_total = 0.0
    vodafone_all_total = 0.0

    for e in visible_expenses:
        amt = float(e.get("total_price") or 0)
        dt = e.get("date", today_str)
        ym = dt[:7] if len(dt) >= 7 else month_prefix
        cat = e.get("category", "Diğer")
        m_tag = e.get("merchant_tag") or normalize_merchant_tag(e.get("merchant", ""))

        total_expenses_all += amt
        if dt == today_str:
            daily_expenses += amt
        if week_start_str <= dt <= today_str:
            weekly_expenses += amt
        if dt.startswith(month_prefix):
            monthly_expenses += amt

        if is_cash_or_debit_payment(e.get("payment_method", "Kredi Kartı")):
            cash_debit_expenses_all += amt
            if dt <= today_str:
                wallet_cash_expenses += amt
        else:
            credit_card_expenses_all += amt

        if e.get("is_bag") or cat == "Poşet & Ambalaj":
            total_bag_count += int(float(e.get("quantity") or 1))
            total_bag_cost += amt

        by_category[cat] = round(by_category.get(cat, 0.0) + amt, 2)
        by_date[dt] = round(by_date.get(dt, 0.0) + amt, 2)
        category_usage_counts[cat] = category_usage_counts.get(cat, 0) + 1

        gid = e.get("group_id", "grp_other")
        if gid in by_group:
            by_group[gid]["all_total"] = round(by_group[gid]["all_total"] + amt, 2)
            by_group[gid]["item_count"] += 1
            if cycle_start <= dt <= cycle_end:
                by_group[gid]["cycle_total"] = round(by_group[gid]["cycle_total"] + amt, 2)

        day_grps = by_date_groups.setdefault(dt, [])
        if not any(dg["id"] == gid for dg in day_grps):
            day_grps.append({"id": gid, "color": e.get("group_color", "#475569"), "name": e.get("group_name", "Diğer")})

        tag_stat = by_merchant_tag.setdefault(
            m_tag,
            {
                "tag": m_tag,
                "merchant": e.get("merchant", m_tag),
                "monthly_total": 0.0,
                "cycle_total": 0.0,
                "cycle_ortak_total": 0.0,
                "cycle_sahsi_total": 0.0,
                "all_total": 0.0,
                "item_count": 0,
            }
        )
        tag_stat["all_total"] = round(tag_stat["all_total"] + amt, 2)
        tag_stat["item_count"] += 1
        if dt.startswith(month_prefix):
            tag_stat["monthly_total"] = round(tag_stat["monthly_total"] + amt, 2)
        if cycle_start <= dt <= cycle_end:
            tag_stat["cycle_total"] = round(tag_stat["cycle_total"] + amt, 2)
            if e.get("expense_scope") == "ortak":
                tag_stat["cycle_ortak_total"] = round(tag_stat["cycle_ortak_total"] + amt, 2)
            else:
                tag_stat["cycle_sahsi_total"] = round(tag_stat["cycle_sahsi_total"] + amt, 2)

        if is_bill_expense(e):
            m_group = bills_by_month.setdefault(
                ym,
                {
                    "month_key": ym,
                    "month_label": format_month_label(ym),
                    "ev_ortak_total": 0.0,
                    "vodafone_sahsi_total": 0.0,
                    "total_all": 0.0,
                    "items": []
                }
            )
            m_group["total_all"] = round(m_group["total_all"] + amt, 2)
            m_group["items"].append(e)
            if e.get("bill_subtype") == "vodafone_sahsi":
                m_group["vodafone_sahsi_total"] = round(m_group["vodafone_sahsi_total"] + amt, 2)
                vodafone_all_total = round(vodafone_all_total + amt, 2)
            else:
                m_group["ev_ortak_total"] = round(m_group["ev_ortak_total"] + amt, 2)
                ev_bills_all_total = round(ev_bills_all_total + amt, 2)

        if e.get("is_tas_ocagi"):
            try:
                _, _, rec_cycle_label = get_15_to_14_cycle(datetime.strptime(dt, "%Y-%m-%d"), cycle_start_day=c_day)
            except Exception:
                rec_cycle_label = cycle_label
            tas_ocagi_all_total = round(tas_ocagi_all_total + amt, 2)
            tas_ocagi_records.append({
                "id": e.get("id"),
                "date": dt,
                "cycle_label": rec_cycle_label,
                "merchant": e.get("merchant", ""),
                "merchant_tag": m_tag,
                "item_name": e.get("item_name", ""),
                "payment_method": e.get("payment_method", "Kredi Kartı"),
                "amount": round(amt, 2),
                "notes": e.get("notes", ""),
                "in_current_cycle": (cycle_start <= dt <= cycle_end)
            })

    total_income = round(sum(float(i.get("amount") or 0) for i in visible_incomes), 2)
    # Tarihi henüz gelmemiş gelir, gider ve kesinti, günü gelene kadar cüzdana işlenmez.
    wallet_income = round(
        sum(float(i.get("amount") or 0) for i in visible_incomes if i.get("date", "") <= today_str), 2
    )
    monthly_income = round(sum(float(i.get("amount") or 0) for i in visible_incomes if i.get("date", "").startswith(month_prefix)), 2)

    total_deductions = round(sum(float(d.get("amount") or 0) for d in visible_deductions), 2)
    wallet_deductions = round(
        sum(float(d.get("amount") or 0) for d in visible_deductions if d.get("date", "") <= today_str), 2
    )
    monthly_deductions = round(sum(float(d.get("amount") or 0) for d in visible_deductions if d.get("date", "").startswith(month_prefix)), 2)

    total_cc_debt = round(sum(float(c.get("remaining_debt") or 0) for c in visible_cards), 2)
    total_cc_paid = round(sum(float(c.get("paid_amount") or 0) for c in visible_cards), 2)

    hand_debt_total_tl = 0.0
    gold_debt_total_tl = 0.0
    hand_debt_paid_tl = 0.0
    gold_breakdown: Dict[str, float] = {}

    # Bütçe limitleri (grup başına, dönemlik) ve kartların bu dönemki harcaması
    budgets = {} if is_restricted else (ledger.get("budgets", {}) or {})
    for gid, g in by_group.items():
        g["budget"] = round(float(budgets.get(gid, 0) or 0), 2)
    for c in visible_cards:
        c["cycle_spend"] = round(sum(
            float(e.get("total_price") or 0) for e in visible_expenses
            if e.get("card_id") == c.get("id") and cycle_start <= e.get("date", "") <= cycle_end
        ), 2)

    fx_rate_warnings: List[Dict[str, Any]] = []
    for hd in visible_hand_debts:
        rem = float(hd.get("remaining_amount") or 0)
        asset = hd.get("asset_type", "TRY")
        tl_val = compute_gold_or_fx_tl_value(asset, rem, prices)
        hand_debt_paid_tl += compute_hand_debt_paid_tl(hd)
        if tl_val is None:
            # Kur girilmedi: yanlış TL (1 TL/birim) yazma; toplama katma ve uyarı ver.
            hd["rate_missing"] = True
            hd["remaining_tl_value"] = 0.0
            hd["unit_rate_tl"] = 0.0
            if rem > 0:
                fx_rate_warnings.append({
                    "id": hd.get("id", ""),
                    "creditor": hd.get("creditor", ""),
                    "asset_type": asset,
                    "remaining_amount": round(rem, 4),
                })
        else:
            hd["rate_missing"] = False
            hd["remaining_tl_value"] = tl_val
            hd["unit_rate_tl"] = float(get_asset_rate(asset, prices))
            hand_debt_total_tl += tl_val
        if hd.get("subtab") == "Altın Borcu" or asset in ["gram_24", "gram_22", "ceyrek", "yarim", "tam", "cumhuriyet"]:
            if tl_val is not None:
                gold_debt_total_tl += tl_val
            gold_breakdown[asset] = round(gold_breakdown.get(asset, 0.0) + rem, 2)

    hand_debt_total_tl = round(hand_debt_total_tl, 2)
    gold_debt_total_tl = round(gold_debt_total_tl, 2)
    hand_debt_paid_tl = round(hand_debt_paid_tl, 2)

    archived_debt_paid_tl = 0.0
    if not is_restricted:
        for arch in ledger.get("archived_debt_payments", []) or []:
            if not isinstance(arch, dict):
                continue
            try:
                tl_val = float(arch.get("tl_amount", 0) or 0)
            except (TypeError, ValueError):
                continue
            if tl_val > 0:
                archived_debt_paid_tl += tl_val
        archived_debt_paid_tl = round(archived_debt_paid_tl, 2)

    aidat_unpaid_total = round(sum(float(a.get("amount") or 0) for a in raw_aidat if a.get("status") != "paid"), 2)
    aidat_unpaid_count = sum(1 for a in raw_aidat if a.get("status") != "paid")
    aidat_paid_total = round(sum(float(a.get("amount") or 0) for a in raw_aidat if a.get("status") == "paid"), 2)

    # True Live Wallet Balance (Hesapta Kalan Para):
    # Giren (Açılış + Gelirler) - Hesaptan Anında Çıkan (Banka Kesintileri + Nakit/Debit Harcamalar + Kart Ödemeleri + Nakit Borç Ödemeleri)
    if is_restricted:
        total_inflow = 0.0
        total_cash_outflow = 0.0
        wallet_balance = 0.0
        wallet_payload = {
            "opening_balance": 0.0,
            "total_inflow": 0.0,
            "total_cash_outflow": 0.0,
            "wallet_balance": 0.0,
            "carryover_balance": 0.0,
            "cycle_balance": 0.0,
            "credit_card_accumulated_all": 0.0,
            "credit_card_cycle_spend": 0.0,
        }
    else:
        total_inflow = round(opening_balance + wallet_income, 2)
        total_cash_outflow = round(
            wallet_deductions + wallet_cash_expenses + total_cc_paid + hand_debt_paid_tl + archived_debt_paid_tl,
            2,
        )
        wallet_balance = round(total_inflow - total_cash_outflow, 2)
        # Devreden bakiye: güncel dönemden önceki tarihli akışlar; bu dönem = kalan fark
        # (tarihsiz kart/borç ödemeleri güncel döneme yazılır). Toplam daima wallet_balance'a eşit.
        carryover_balance = dated_cash_balance(
            raw_expenses, raw_incomes, raw_deductions, opening_balance, before=cur_start
        )
        wallet_payload = {
            "carryover_balance": carryover_balance,
            "cycle_balance": round(wallet_balance - carryover_balance, 2),
            "opening_balance": round(opening_balance, 2),
            "total_inflow": total_inflow,
            "total_cash_outflow": total_cash_outflow,
            "wallet_balance": wallet_balance,
            "credit_card_accumulated_all": round(credit_card_expenses_all, 2),
            "credit_card_cycle_spend": cycle_stats["cycle_card_expenses"],
        }

    # Dönem başı uyarısı tarihe bağlı değil: ayar açıksa gönderilir; istemci, son görülen/kapatılan
    # dönemle previous_closing.cycle_end'i karşılaştırıp gösterip göstermeyeceğine karar verir.
    show_morning_closing_banner = bool(settings.get("show_morning_closing_banner", True))

    if is_restricted:
        vis_by_receipt: Dict[str, List[Dict[str, Any]]] = {}
        for e in visible_expenses:
            rid = e.get("receipt_id")
            if rid:
                vis_by_receipt.setdefault(rid, []).append(e)
        visible_receipts = []
        for r in ledger.get("receipts", []):
            rid = r.get("id")
            if rid in vis_by_receipt:
                rc = copy.deepcopy(r)
                rc["item_count"] = len(vis_by_receipt[rid])
                rc["total_amount"] = round(sum(float(x.get("total_price") or 0) for x in vis_by_receipt[rid]), 2)
                visible_receipts.append(rc)
        safe_settings = {k: v for k, v in settings.items() if k != "users"}
        safe_settings["opening_balance"] = 0.0
    else:
        visible_receipts = ledger.get("receipts", [])
        safe_settings = {k: v for k, v in settings.items() if k != "users"}

    safe_ledger = {
        "settings": {
            **safe_settings,
            "users": [
                {"id": u["id"], "name": u["name"], "role": u["role"], "color": u.get("color", "#3b82f6"), "enabled": u.get("enabled", True)}
                for u in users
            ],
        },
        "categories": ledger.get("categories", {}),
        "incomes": visible_incomes,
        "bank_deductions": visible_deductions,
        "receipts": visible_receipts,
        "expenses": visible_expenses,
        "credit_cards": visible_cards,
        "hand_debts": visible_hand_debts,
        "aidat_ledger": raw_aidat,
        "settlements": raw_settlements,
        "custom_entries": [] if is_restricted else ledger.get("custom_entries", []),
        "goals": [] if is_restricted else ledger.get("goals", []),
        # Tekrarlayan işlemler: güncel dönemde eklenip eklenmediği işaretli
        "recurring": [] if is_restricted else [
            {**r, "done_this_cycle": cur_start in r.get("applied_cycles", [])}
            for r in ledger.get("recurring", [])
        ],
    }

    summary = {
        "today": today_str,
        "viewer_user_id": viewer_user_id,
        "available_cycles": available_cycles,
        **cycle_stats,
        "wallet": wallet_payload,
        "previous_closing": prev_closing_stats,
        "closings_archive": [] if is_restricted else load_all_closings(),
        "show_morning_closing_banner": show_morning_closing_banner,
        "daily_expenses": round(daily_expenses, 2),
        "weekly_expenses": round(weekly_expenses, 2),
        "monthly_expenses": round(monthly_expenses, 2),
        "total_expenses_all": round(total_expenses_all, 2),
        "total_income": total_income,
        "monthly_income": monthly_income,
        "total_deductions": total_deductions,
        "monthly_deductions": monthly_deductions,
        "total_cc_debt": total_cc_debt,
        "hand_debt_total_tl": hand_debt_total_tl,
        "fx_rate_missing": bool(fx_rate_warnings),
        "fx_rate_warnings": fx_rate_warnings,
        "gold_debt_total_tl": gold_debt_total_tl,
        "gold_breakdown": gold_breakdown,
        "total_all_debts_tl": round(total_cc_debt + hand_debt_total_tl + aidat_unpaid_total, 2),
        "net_cash_flow": wallet_balance,
        "total_bag_count": total_bag_count,
        "total_bag_cost": round(total_bag_cost, 2),
        "by_category": by_category,
        "by_group": by_group,
        "by_date_groups": by_date_groups,
        "category_usage_counts": category_usage_counts,
        "by_merchant_tag": by_merchant_tag,
        "by_date": dict(sorted(by_date.items())),
        "bills_by_month": dict(sorted(bills_by_month.items(), reverse=True)),
        "ev_bills_all_total": ev_bills_all_total,
        "vodafone_all_total": vodafone_all_total,
        "monthly_aidat_amount": float(settings.get("monthly_aidat_amount", 500.0)),
        "aidat_unpaid_total": aidat_unpaid_total,
        "aidat_unpaid_count": aidat_unpaid_count,
        "aidat_paid_total": aidat_paid_total,
        "tas_ocagi_all_total": tas_ocagi_all_total,
        "tas_ocagi_records": sorted(tas_ocagi_records, key=lambda r: r.get("date", ""), reverse=True),
    }

    return safe_ledger, summary
