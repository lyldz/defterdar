"""Defterdar API uçtan uca stres testi (Android istemcisinin gönderdiği gövdelerle).

Kullanım: python3 tests/e2e_api_stress.py http://127.0.0.1:8799 1234
Yalnızca TEST sunucusuna karşı çalıştır; veri ekler/siler.
"""
import json
import random
import statistics
import sys
import time
import urllib.error
import urllib.request
from datetime import date, timedelta
from http.cookiejar import CookieJar

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8799"
PIN = sys.argv[2] if len(sys.argv) > 2 else "1234"
random.seed(42)
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(CookieJar()))
TIMINGS: dict = {}
FAILS: list = []


def _key(method, path):
    parts = path.split("?")[0].split("/")
    parts = [p if not any(ch.isdigit() for ch in p) and p != "yok" else "{id}" for p in parts]
    return f"{method} {'/'.join(parts)}"


def call(method, path, body=None, expect=200):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method, headers={"Content-Type": "application/json"})
    t = time.perf_counter()
    try:
        with opener.open(req, timeout=30) as r:
            code, raw = r.status, r.read()
    except urllib.error.HTTPError as e:
        code, raw = e.code, e.read()
    TIMINGS.setdefault(_key(method, path), []).append((time.perf_counter() - t) * 1000)
    ok = code == expect if isinstance(expect, int) else code in expect
    if not ok:
        FAILS.append(f"{method} {path} -> {code} (beklenen {expect}): {raw[:200]!r}")
    try:
        return json.loads(raw)
    except Exception:
        return {}


def check(cond, msg):
    if not cond:
        FAILS.append("DOĞRULAMA: " + msg)


def ledger(cycle=None):
    return call("GET", "/api/ledger" + (f"?cycle_start={cycle}" if cycle else ""))


def r2(x):
    return round(x + 1e-9, 2)


def verify(tag):
    """Özet alanlarını ham kayıtlardan bağımsız hesaplayıp karşılaştır + öksüz kayıt kontrolü."""
    d = ledger()
    L, S = d["ledger"], d["summary"]
    exps = L["expenses"]
    check(abs(S["total_expenses_all"] - r2(sum(e["total_price"] for e in exps))) < 0.011, f"{tag}: total_expenses_all")
    check(abs(S["total_income"] - r2(sum(i["amount"] for i in L["incomes"]))) < 0.011, f"{tag}: total_income")
    check(abs(S["total_deductions"] - r2(sum(x["amount"] for x in L["bank_deductions"]))) < 0.011, f"{tag}: total_deductions")
    check(abs(S["total_cc_debt"] - r2(sum(c["remaining_debt"] for c in L["credit_cards"]))) < 0.011, f"{tag}: total_cc_debt")
    cs, ce = S["cycle_start"], S["cycle_end"]
    in_c = [e for e in exps if cs <= e["date"] <= ce]
    check(abs(S["cycle_total"] - r2(sum(e["total_price"] for e in in_c))) < 0.011, f"{tag}: cycle_total")
    check(abs(S["cycle_ortak_total"] + S["cycle_sahsi_total"] - S["cycle_total"]) < 0.02, f"{tag}: ortak+şahsi != toplam")
    check(abs(S["cycle_cash_expenses"] + S["cycle_card_expenses"] - S["cycle_total"]) < 0.02, f"{tag}: nakit+kart != toplam")
    check(abs(sum(S["by_category"].values()) - S["total_expenses_all"]) < 0.05, f"{tag}: by_category toplamı")
    check(abs(sum(S["by_date"].values()) - S["total_expenses_all"]) < 0.05, f"{tag}: by_date toplamı")
    exp_ids = {e["id"] for e in exps}
    for r in L["receipts"]:
        items = [e for e in exps if e.get("receipt_id") == r["id"]]
        check(len(items) == r["item_count"], f"{tag}: fiş {r['id']} item_count {r['item_count']} != {len(items)}")
        check(abs(r2(sum(e["total_price"] for e in items)) - r["total_amount"]) < 0.011, f"{tag}: fiş {r['id']} toplam tutarsız")
    rids = {r["id"] for r in L["receipts"]}
    for e in exps:
        check(not e.get("receipt_id") or e["receipt_id"] in rids, f"{tag}: harcama {e['id']} öksüz receipt_id")
    for a in L.get("aidat_ledger", []):
        check(not a.get("expense_id") or a["expense_id"] in exp_ids, f"{tag}: aidat {a['id']} öksüz expense_id")
    return d


def main():
    call("POST", "/api/auth/login", {"pin": PIN})
    base = verify("başlangıç")
    n0 = len(base["ledger"]["expenses"])
    today = date.fromisoformat(base["summary"]["today"])
    days = [(today - timedelta(days=i)).isoformat() for i in range(30, 0, -1)]

    # Kategori / kur alanları
    call("POST", "/api/categories", {"group": "expenses", "name": "Test Hobi"})
    call("POST", "/api/categories", {"group": "incomes", "name": "Test Kira Geliri"})
    call("POST", "/api/categories/toggle-hide", {"group": "expenses", "name": "Test Hobi"})
    call("POST", "/api/categories/toggle-hide", {"group": "expenses", "name": "Test Hobi"})
    call("PUT", "/api/gold-prices", {"gram_24": 6120.55, "gram_22": 5600.1, "ceyrek": 10200, "yarim": 20400,
                                     "tam": 40800, "cumhuriyet": 41250.75, "usd": 50.9, "eur": 55.85})

    # 1 aylık veri
    merchants = [("BİM", "Market"), ("A101", "Market"), ("Migros", "Market"), ("Simit Sarayı", "Fırın & Unlu Mamul"),
                 ("Shell", "Akaryakıt"), ("Eczane Hayat", "Sağlık & İlaç"), ("Trendyol", "Giyim"), ("Starbucks", "Yeme & İçme"),
                 ("Metro İstanbulkart", "Ulaşım"), ("LC Waikiki", "Giyim"), ("Teknosa", "Elektronik"), ("Burger King", "Yeme & İçme")]
    cats = set(base["ledger"]["categories"]["expenses"])
    created = {"expenses": [], "incomes": [], "deds": [], "cards": [], "hd": [], "receipts": []}
    for i, d in enumerate(days):
        for _ in range(random.randint(2, 3)):
            m, c = random.choice(merchants)
            c = c if c in cats else "Diğer"
            price = random.choice([round(random.uniform(8, 950), 2), float(random.randint(10, 600))])
            r = call("POST", "/api/expenses", {
                "date": d, "merchant": m, "item_name": f"{m} alışveriş {i}", "category": c, "quantity": random.choice([1, 1, 1, 2, 3]),
                "unit_price": price, "payment_method": random.choice(["Kredi Kartı", "Nakit / Banka Hesabı"]),
                "expense_scope": random.choice(["ortak", "sahsi"]), "is_tas_ocagi": False, "is_bag": False,
                "notes": random.choice(["", "indirimli", "taksitli 3 ay", "acil"])})
            if r.get("item"):
                created["expenses"].append(r["item"]["id"])
        if i % 6 == 0:  # fiş: kalem kalem + poşet
            r = call("POST", "/api/receipts/bulk", {
                "date": d, "merchant": "Migros", "source_type": "Market Fişi", "payment_method": "Kredi Kartı",
                "notes": "haftalık", "items": [
                    {"date": d, "merchant": "Migros", "item_name": "Süt 1L", "category": "Market", "quantity": 2, "unit_price": 34.95},
                    {"date": d, "merchant": "Migros", "item_name": "Ekmek", "category": "Fırın & Unlu Mamul", "quantity": 1, "unit_price": 15},
                    {"date": d, "merchant": "Migros", "item_name": "Poşet", "category": "Poşet & Ambalaj", "quantity": 2, "unit_price": 0.25, "is_bag": True}]})
            if r.get("receipt"):
                created["receipts"].append(r["receipt"]["id"])
    r = call("POST", "/api/payroll", {"date": days[0], "title": "Kasım Maaşı", "gross_earned": 62000, "payroll_deduction": 13450.5,
                                     "net_received": 48549.5, "kmh_bank_deduction": 1250.75, "bank_name": "Ziraat",
                                     "kmh_category": "Ek Hesap (KMH) Kesintisi / Faizi", "notes": "maaş + KMH"})
    created["incomes"].append(r["income"]["id"])
    created["deds"].append(r["deduction"]["id"])
    for d, t, c, a in [(days[7], "Freelance logo", "Ek İş / Freelance", 3500), (days[14], "Nöbet ücreti", "Fazla Mesai / Nöbet", 2750.4),
                       (days[20], "Cashback", "İade / Cashback", 87.65), (days[25], "Kira geliri", "Test Kira Geliri", 9000)]:
        created["incomes"].append(call("POST", "/api/incomes", {"date": d, "title": t, "category": c, "amount": a,
                                                                "gross_earned": a, "payroll_deduction": 0, "notes": "ek gelir"})["item"]["id"])
    for d, t, c, a in [(days[3], "Hesap işletim ücreti", "Banka Kesintisi / Masraf", 45.5), (days[10], "BES", "BES / Sigorta Kesintisi", 1000),
                       (days[18], "EFT ücreti", "Vergi / Harç / EFT Ücreti", 8.75)]:
        created["deds"].append(call("POST", "/api/bank-deductions", {"date": d, "title": t, "category": c, "bank_name": "Ziraat",
                                                                     "amount": a, "notes": "otomatik"})["item"]["id"])
    for cn, bn, debt, mn, paid in [("Bonus", "Garanti", 18450.9, 5535.27, 0), ("World", "Yapı Kredi", 7200, 2160, 1000), ("Axess", "Akbank", 0.0, 0, 0)]:
        created["cards"].append(call("POST", "/api/credit-cards", {"card_name": cn, "bank_name": bn, "statement_debt": debt, "min_payment": mn,
                                                                   "due_date": days[-1], "paid_amount": paid, "notes": "ekstre"})["item"]["id"])
    call("POST", f"/api/credit-cards/{created['cards'][0]}/pay", {"amount": 5535.27, "date": days[22], "notes": "asgari"})
    call("POST", f"/api/credit-cards/{created['cards'][1]}/pay", {"amount": 9999, "date": days[23], "notes": "fazla ödeme"})
    for sub, cr, at, al, amt in [("Altın Borcu", "Annem", "gram_24", "24 Ayar Gram Altın", 12.5), ("Altın Borcu", "Kardeşim", "ceyrek", "Çeyrek Altın", 3),
                                 ("Nakit / Döviz", "Ahmet", "TRY", "Türk Lirası", 15000), ("Nakit / Döviz", "Mehmet", "usd", "Amerikan Doları", 400)]:
        created["hd"].append(call("POST", "/api/hand-debts", {"subtab": sub, "creditor": cr, "asset_type": at, "asset_label": al,
                                                              "borrowed_amount": amt, "paid_amount": 0, "borrow_date": days[2],
                                                              "due_date": days[-1], "notes": "elden"})["item"]["id"])
    call("POST", f"/api/hand-debts/{created['hd'][0]}/pay", {"amount": 2.25, "date": days[15], "notes": "kısmi"})
    call("POST", f"/api/hand-debts/{created['hd'][2]}/pay", {"amount": 2500, "date": days[16], "notes": "taksit"})
    call("POST", "/api/aidat", {"month_key": today.strftime("%Y-%m"), "amount": 750, "status": "paid", "paid_date": days[5], "notes": "aidat"})
    aid = call("POST", "/api/aidat", {"month_key": "2026-12", "amount": 750, "status": "unpaid", "notes": ""})["item"]["id"]
    call("POST", f"/api/aidat/{aid}/pay")
    call("POST", "/api/custom-entries", {"tab_name": "Test Hobi", "subtab_name": "Genel", "date": days[9], "title": "Boya seti", "amount": 340.9, "unit": "TRY", "notes": "x"})
    # Sunucu borcu aşan mahsuplaşmayı reddeder: tutar ve yön o anki borca göre seçilir
    net = ledger()["summary"]["settlement"]["net_balance"]
    if abs(net) >= 0.01:
        debtor, creditor = ("user_2", "user_1") if net > 0 else ("user_1", "user_2")
        call("POST", "/api/settlements", {"cycle_start": base["summary"]["cycle_start"], "amount": min(500, round(abs(net), 2)), "from_user": debtor, "to_user": creditor, "date": days[-1], "notes": "mahsup"})
    after_add = verify("ekleme sonrası")
    n_added = len(after_add["ledger"]["expenses"]) - n0

    # 16 düzenleme: tutar, kategori, tarih, ödeme, kapsam, not, satıcı
    for j, eid in enumerate(created["expenses"][:16]):
        cur = ledger()
        before = cur["summary"]["total_expenses_all"]
        old = next(e for e in cur["ledger"]["expenses"] if e["id"] == eid)
        new_price = round(old["unit_price"] + 11.11, 2)
        r = call("PUT", f"/api/expenses/{eid}", {"unit_price": new_price, "quantity": old["quantity"], "category": "Yeme & İçme",
                                                 "date": days[(j * 3) % 30], "payment_method": "Nakit / Banka Hesabı",
                                                 "expense_scope": "sahsi", "notes": f"düzenlendi {j}", "merchant": old["merchant"] + " (d)"})
        delta = round(new_price * old["quantity"], 2) - old["total_price"]
        check(abs(r["summary"]["total_expenses_all"] - (before + delta)) < 0.02, f"düzenleme {eid}: özet anında güncellenmedi")
    verify("düzenleme sonrası")

    # 14 silme: tekil harcamalar + fiş kalemi + tüm fiş + gelir/kesinti/kart/borç
    for eid in created["expenses"][-8:]:
        call("DELETE", f"/api/expenses/{eid}")
    rec = ledger()["ledger"]
    for e in [e for e in rec["expenses"] if e.get("receipt_id") == created["receipts"][0]][:1]:
        call("DELETE", f"/api/expenses/{e['id']}")
    for e in [e for e in rec["expenses"] if e.get("receipt_id") == created["receipts"][1]]:
        call("DELETE", f"/api/expenses/{e['id']}")
    # gelir/kesinti/kart/borç/aidat düzenleme
    inc = call("PUT", f"/api/incomes/{created['incomes'][1]}", {"amount": 3600.5, "category": "Ek İş / Freelance", "date": days[8]})["item"]
    check(inc["amount"] == 3600.5 and inc["date"] == days[8], "gelir düzenlenemedi")
    call("PUT", f"/api/incomes/{created['incomes'][1]}", {"date": "08-11-2026"}, expect=422)
    ded = call("PUT", f"/api/bank-deductions/{created['deds'][1]}", {"amount": 1100, "bank_name": "Garanti"})["item"]
    check(ded["amount"] == 1100 and ded["bank_name"] == "Garanti", "kesinti düzenlenemedi")
    card = call("PUT", f"/api/credit-cards/{created['cards'][0]}", {"statement_debt": 20000, "due_date": days[-1]})["item"]
    check(abs(card["remaining_debt"] - (20000 - card["paid_amount"])) < 0.01, "kart kalan borcu yeniden hesaplanmadı")
    hd = call("PUT", f"/api/hand-debts/{created['hd'][0]}", {"borrowed_amount": 15, "creditor": "Annem (d)"})["item"]
    check(abs(hd["remaining_amount"] - (15 - hd["paid_amount"])) < 0.001, "borç kalanı yeniden hesaplanmadı")
    call("PUT", "/api/incomes/yok", {"amount": 1}, expect=404)
    verify("diğer düzenlemeler sonrası")
    # bütçe limiti
    grp = next(iter(ledger()["summary"]["by_group"]))
    b = call("PUT", "/api/budgets", {"budgets": {grp: 2500}})["summary"]["by_group"][grp]
    check(b["budget"] == 2500, "bütçe kaydedilmedi")
    call("PUT", "/api/budgets", {"budgets": {"yok": 1}}, expect=422)
    # tekrarlayan işlem: oluştur -> uygula -> aynı dönem 2. kez 409 -> sil
    n_inc = len(ledger()["ledger"]["incomes"])
    rcr = call("POST", "/api/recurring", {"kind": "income", "title": "Kira geliri", "amount": 9000, "category": "Kira / Yatırım Geliri"})["item"]
    check(not next(r for r in ledger()["ledger"]["recurring"] if r["id"] == rcr["id"])["done_this_cycle"], "yeni tekrarlayan 'eklendi' görünüyor")
    call("POST", f"/api/recurring/{rcr['id']}/apply", {"amount": 9250})
    after = ledger()["ledger"]
    check(len(after["incomes"]) == n_inc + 1 and any(i["amount"] == 9250 for i in after["incomes"]), "tekrarlayan gelir eklenmedi")
    check(next(r for r in after["recurring"] if r["id"] == rcr["id"])["done_this_cycle"], "tekrarlayan 'eklendi' işaretlenmedi")
    call("POST", f"/api/recurring/{rcr['id']}/apply", {}, expect=409)
    rexp = call("POST", "/api/recurring", {"kind": "expense", "title": "Netflix", "amount": 229.99, "category": "Diğer",
                                           "merchant": "Netflix", "payment_method": "Kredi Kartı", "expense_scope": "sahsi",
                                           "card_id": created["cards"][0], "mark_applied_date": None})["item"]
    call("POST", f"/api/recurring/{rexp['id']}/apply", {})
    card = next(c for c in ledger()["ledger"]["credit_cards"] if c["id"] == created["cards"][0])
    check(card["cycle_spend"] >= 229.99, "kart dönem harcaması hesaplanmadı")
    call("DELETE", f"/api/recurring/{rcr['id']}")
    call("DELETE", "/api/recurring/yok", expect=404)
    verify("bütçe/tekrarlayan sonrası")
    # fiş kalemi düzenleme -> fiş toplamı güncellenmeli (verify kontrol eder)
    item = next(e for e in rec["expenses"] if e.get("receipt_id") == created["receipts"][2])
    call("PUT", f"/api/expenses/{item['id']}", {"unit_price": 99.99})
    # aidat ödemesinin harcamasını silmek aidatı öksüz bırakmamalı
    paid = next(a for a in rec["aidat_ledger"] if a.get("expense_id"))
    call("PUT", f"/api/aidat/{paid['id']}", {"amount": 800, "notes": "zam"})
    check(next(e for e in ledger()["ledger"]["expenses"] if e["id"] == paid["expense_id"])["total_price"] == 800, "aidat tutarı harcamaya yansımadı")
    call("DELETE", f"/api/expenses/{paid['expense_id']}")
    check(next(a for a in ledger()["ledger"]["aidat_ledger"] if a["id"] == paid["id"])["status"] == "unpaid", "aidat harcaması silinince aidat ödenmiş kaldı")
    call("DELETE", f"/api/incomes/{created['incomes'][-1]}")
    call("DELETE", f"/api/bank-deductions/{created['deds'][-1]}")
    call("DELETE", f"/api/credit-cards/{created['cards'][-1]}")
    call("DELETE", f"/api/hand-debts/{created['hd'][-1]}")
    final = verify("silme sonrası")

    # Hatalı / boş girdiler: 5xx olmamalı, saçma veri kabul edilmemeli
    for body in [{}, {"date": "", "merchant": "", "item_name": "", "category": "", "unit_price": 0},
                 {"date": "2026-11-01", "merchant": "x", "item_name": "x", "category": "Market", "unit_price": "abc"}]:
        call("POST", "/api/expenses", body, expect=(400, 422))
    call("POST", "/api/expenses", {"date": "31-12-2026", "merchant": "x", "item_name": "x", "category": "Market", "unit_price": 5}, expect=(400, 422))
    call("POST", "/api/expenses", {"date": "2026-11-01", "merchant": "x", "item_name": "x", "category": "Market", "unit_price": 5, "quantity": 0}, expect=(400, 422))
    call("POST", "/api/incomes", {"date": "2026-11-01", "title": "x", "amount": -1}, expect=(400, 422))
    for p in ["/api/expenses/yok", "/api/incomes/yok", "/api/bank-deductions/yok", "/api/credit-cards/yok", "/api/hand-debts/yok", "/api/aidat/yok"]:
        call("DELETE", p, expect=404)
    call("PUT", "/api/expenses/yok", {"notes": "x"}, expect=404)
    call("POST", "/api/credit-cards/yok/pay", {"amount": 1}, expect=404)
    check(len(ledger()["ledger"]["expenses"]) == len(final["ledger"]["expenses"]), "hatalı girdi deftere yazıldı")

    # Dönem filtreleri
    for c in final["summary"]["available_cycles"]:
        d = ledger(c["start"])
        manual = r2(sum(e["total_price"] for e in d["ledger"]["expenses"] if c["start"] <= e["date"] <= c["end"]))
        check(abs(d["summary"]["cycle_total"] - manual) < 0.02, f"dönem {c['start']} toplamı {d['summary']['cycle_total']} != {manual}")
    ledger("1999-01-01")  # bilinmeyen dönem -> güncel döneme düşmeli

    print(f"Eklenen harcama satırı: {n_added}, gelir: {len(created['incomes'])}, kesinti: {len(created['deds'])}, "
          f"kart: {len(created['cards'])}, borç: {len(created['hd'])}, fiş: {len(created['receipts'])}")
    print(f"Son durum: {len(final['ledger']['expenses'])} harcama, cüzdan {final['summary']['wallet']['wallet_balance']}, "
          f"/api/ledger yanıtı {len(json.dumps(final)) // 1024} KB")
    print("\nSüreler (ms)                                     adet  medyan   p95    maks")
    for k, v in sorted(TIMINGS.items()):
        v = sorted(v)
        print(f"  {k:45s} {len(v):4d} {statistics.median(v):7.1f} {v[max(0, int(len(v) * .95) - 1)]:6.1f} {v[-1]:6.1f}")
    print(f"\nHATALAR ({len(FAILS)}):")
    for f in FAILS:
        print("  -", f)
    sys.exit(1 if FAILS else 0)


if __name__ == "__main__":
    main()
