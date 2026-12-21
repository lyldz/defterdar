"""Kalan para = devreden bakiye + bu dönem; eski toplamla birebir aynı, kapanışta saklanır."""
import unittest
from datetime import datetime
from unittest.mock import patch

import accounting
import storage


def _ledger():
    ledger = storage.ensure_defaults({})
    ledger["settings"]["auto_closing_snapshot"] = False
    ledger["settings"]["opening_balance"] = 1000.0
    ledger["incomes"] = [
        {"date": "2026-10-20", "amount": 500.0},    # eski dönem
        {"date": "2026-11-20", "amount": 300.0},    # önceki dönem
        {"date": "2026-12-16", "amount": 200.0},    # güncel dönem
    ]
    ledger["bank_deductions"] = [
        {"date": "2026-11-25", "amount": 50.0},
        {"date": "2026-12-16", "amount": 25.0},
    ]
    ledger["expenses"] = [
        {"id": "a", "date": "2026-10-21", "total_price": 100.0, "payment_method": "Nakit", "expense_scope": "ortak"},
        {"id": "b", "date": "2026-11-22", "total_price": 60.0, "payment_method": "Nakit", "expense_scope": "ortak"},
        {"id": "c", "date": "2026-11-23", "total_price": 999.0, "payment_method": "Kredi Kartı", "expense_scope": "ortak"},
        {"id": "d", "date": "2026-12-17", "total_price": 40.0, "payment_method": "Nakit", "expense_scope": "sahsi"},
    ]
    # tarihsiz çıkışlar (kart ödemesi) da toplama girer
    ledger["credit_cards"] = [{"id": "k", "paid_amount": 70.0, "remaining_debt": 0.0}]
    return ledger


class CarryoverTests(unittest.TestCase):
    def _summary(self, ledger, **kw):
        with patch.object(accounting, "datetime", wraps=datetime) as clock, \
             patch.object(accounting, "load_all_closings", return_value=[]):
            clock.now.return_value = datetime(2026, 12, 18, 12)
            return accounting.compute_summary(ledger, **kw)[1]

    def test_carryover_plus_cycle_equals_wallet_balance(self):
        w = self._summary(_ledger())["wallet"]
        # 1000 + 500 + 300 - 50 - 100 - 60 = 1590 (kart harcaması nakit çıkış değil)
        self.assertEqual(w["carryover_balance"], 1590.0)
        # toplam: 1000+1000(gelir) - (75 banka + 200 nakit + 70 kart ödemesi) = 1655
        self.assertEqual(w["wallet_balance"], 1655.0)
        self.assertEqual(w["cycle_balance"], 65.0)
        self.assertEqual(round(w["carryover_balance"] + w["cycle_balance"], 2), w["wallet_balance"])

    def test_wallet_balance_unchanged_for_existing_ledgers(self):
        """Eski formül: açılış + gelirler - (kesintiler + nakit harcama + kart ödemesi)."""
        ledger = _ledger()
        old = round(
            1000.0 + sum(i["amount"] for i in ledger["incomes"])
            - sum(d["amount"] for d in ledger["bank_deductions"])
            - sum(e["total_price"] for e in ledger["expenses"] if e["payment_method"] == "Nakit")
            - 70.0,
            2,
        )
        self.assertEqual(self._summary(ledger)["wallet"]["wallet_balance"], old)

    def test_negative_carryover(self):
        ledger = _ledger()
        ledger["settings"]["opening_balance"] = 0.0
        ledger["expenses"].append(
            {"id": "e", "date": "2026-11-30", "total_price": 5000.0, "payment_method": "Nakit", "expense_scope": "ortak"}
        )
        w = self._summary(ledger)["wallet"]
        self.assertLess(w["carryover_balance"], 0)
        self.assertEqual(round(w["carryover_balance"] + w["cycle_balance"], 2), w["wallet_balance"])

    def test_cycle_totals_start_from_zero_in_new_cycle(self):
        ledger = _ledger()
        with patch.object(accounting, "datetime", wraps=datetime) as clock, \
             patch.object(accounting, "load_all_closings", return_value=[]):
            clock.now.return_value = datetime(2027, 1, 15, 9)  # yeni dönem, kayıt yok
            s = accounting.compute_summary(ledger)[1]
        self.assertEqual(
            (s["cycle_total"], s["cycle_income"], s["cycle_ortak_total"], s["cycle_sahsi_total"], s["cycle_fatura_total"]),
            (0.0, 0.0, 0.0, 0.0, 0.0),
        )
        w = s["wallet"]
        # Tarihsiz kart ödemesi (70) güncel döneme yazılır; toplam yine eski kalan paraya eşit.
        self.assertEqual(w["cycle_balance"], -70.0)
        self.assertEqual(round(w["carryover_balance"] + w["cycle_balance"], 2), w["wallet_balance"])

    def test_closing_snapshot_stores_carryover_and_closing_balance(self):
        ledger = _ledger()
        s = self._summary(ledger)
        prev = s["previous_closing"]  # 2026-11-15 .. 2026-12-14
        self.assertEqual(prev["carryover_balance"], 1000.0 + 500.0 - 100.0)  # 1400
        # dönem sonu: +300 gelir -50 kesinti -60 nakit
        self.assertEqual(prev["closing_balance"], 1590.0)
        # güncel dönemin devri = önceki dönemin kapanış bakiyesi
        self.assertEqual(s["wallet"]["carryover_balance"], prev["closing_balance"])


if __name__ == "__main__":
    unittest.main()
