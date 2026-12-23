"""Dönem geçişi senaryoları (#45): aynı defterde 14'ü -> 15'i, kapanıştan sonra ekleme, gelecek tarihli kayıt.

Devreden bakiye ve gelecek tarihli gelir senaryoları ilgili PR'larda (#40, #44) kendi test dosyalarındadır.
"""
import shutil
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from unittest.mock import patch

import accounting
import storage


def _expense(i, date, amount, scope="ortak", pay="Nakit"):
    return {"id": f"e{i}", "date": date, "total_price": amount, "expense_scope": scope, "payment_method": pay}


class CycleTransitionTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="defterdar_transition_"))
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.tmp / "defterdar.json"),
            patch.object(storage, "BACKUPS_DIR", self.tmp / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp / "closings"),
        ]
        for p in self.patchers:
            p.start()
        clock = patch.object(accounting, "datetime", wraps=datetime)
        self.clock = clock.start()
        self.patchers.append(clock)

    def tearDown(self):
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp, ignore_errors=True)

    def _ledger(self):
        ledger = storage.ensure_defaults({})
        ledger["settings"]["opening_balance"] = 1000.0
        ledger["expenses"] = [
            _expense(1, "2026-11-20", 60.0),
            _expense(2, "2026-12-14", 100.0),           # eski dönemin son günü
            _expense(3, "2026-12-15", 40.0, "sahsi"),   # yeni dönemin ilk günü
        ]
        ledger["incomes"] = [{"id": "i1", "date": "2026-11-25", "amount": 500.0}]
        return ledger

    def _summary(self, ledger, now):
        self.clock.now.return_value = now
        return accounting.compute_summary(ledger)[1]

    def test_same_ledger_switches_cycle_between_14th_and_15th(self):
        ledger = self._ledger()
        before = self._summary(ledger, datetime(2026, 12, 14, 23, 59))
        after = self._summary(ledger, datetime(2026, 12, 15, 0, 0))

        self.assertEqual((before["cycle_start"], before["cycle_end"]), ("2026-11-15", "2026-12-14"))
        self.assertEqual(before["cycle_total"], 160.0)
        self.assertEqual((after["cycle_start"], after["cycle_end"]), ("2026-12-15", "2027-01-14"))
        # Yeni dönem toplamları sıfırdan başlar: sadece 15'inde girilen şahsi 40 TL
        self.assertEqual((after["cycle_total"], after["cycle_ortak_total"], after["cycle_sahsi_total"]), (40.0, 0.0, 40.0))
        self.assertEqual(after["cycle_income"], 0.0)
        # Önceki dönem özeti eski dönemi gösterir
        self.assertEqual(after["previous_closing"]["cycle_end"], "2026-12-14")
        self.assertEqual(after["previous_closing"]["cycle_total"], 160.0)

    def test_wallet_balance_is_continuous_across_the_boundary(self):
        ledger = self._ledger()
        before = self._summary(ledger, datetime(2026, 12, 14, 23, 59))["wallet"]["wallet_balance"]
        after = self._summary(ledger, datetime(2026, 12, 15, 0, 0))["wallet"]["wallet_balance"]
        self.assertEqual(before, after + 40.0)  # 15 Aralık tarihli gider gününde düşer
        self.assertEqual(after, 1000.0 + 500.0 - 60.0 - 100.0 - 40.0)

    def test_closing_is_sealed_on_the_15th_not_on_the_14th(self):
        ledger = self._ledger()
        self._summary(ledger, datetime(2026, 12, 14, 23, 59))
        self.assertEqual(storage.load_all_closings(), [])
        self._summary(ledger, datetime(2026, 12, 15, 0, 0))
        closings = storage.load_all_closings()
        self.assertEqual([c["cycle_end"] for c in closings], ["2026-12-14"])
        self.assertEqual(closings[0]["cycle_total"], 160.0)

    def test_expense_added_after_closing_updates_the_archived_cycle(self):
        ledger = self._ledger()
        self._summary(ledger, datetime(2026, 12, 16, 9, 0))
        self.assertEqual(storage.load_all_closings()[0]["cycle_total"], 160.0)

        ledger["expenses"].append(_expense(4, "2026-12-10", 25.0))
        accounting.refresh_closing_snapshots(ledger, ["2026-12-10"])
        archived = storage.load_all_closings()[0]
        self.assertEqual(archived["cycle_total"], 185.0)
        self.assertEqual(archived["revision"], 2)

        after = self._summary(ledger, datetime(2026, 12, 17, 9, 0))
        self.assertEqual(after["previous_closing"]["cycle_total"], 185.0)
        self.assertEqual(after["cycle_total"], 40.0)  # güncel dönem etkilenmez

    def test_future_dated_expense_stays_out_of_current_cycle_and_closings(self):
        ledger = self._ledger()
        ledger["expenses"].append(_expense(9, "2027-03-05", 700.0))
        now = self._summary(ledger, datetime(2026, 12, 18, 12, 0))
        self.assertEqual(now["cycle_total"], 40.0)
        self.assertTrue(all(c["cycle_total"] != 700.0 for c in storage.load_all_closings()))
        # Tarihi gelen dönemde görünür
        later = self._summary(ledger, datetime(2027, 3, 10, 12, 0))
        self.assertEqual((later["cycle_start"], later["cycle_total"]), ("2027-02-15", 700.0))

    def test_cycle_start_day_change_moves_the_boundary(self):
        ledger = self._ledger()
        ledger["settings"]["cycle_start_day"] = 1
        s = self._summary(ledger, datetime(2026, 12, 20, 12, 0))
        self.assertEqual((s["cycle_start"], s["cycle_end"]), ("2026-12-01", "2026-12-31"))
        self.assertEqual(s["cycle_total"], 140.0)  # 12-14 (100) + 12-15 (40)


if __name__ == "__main__":
    unittest.main()
