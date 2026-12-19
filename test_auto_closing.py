"""Bitmiş dönemlerin kapanışı, ekran açılmasa da sunucu tarafından alınır."""
import shutil
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from unittest.mock import patch

import accounting
import app as defterdar_app
import storage

NOW = datetime(2026, 12, 18, 12)  # güncel dönem: 2026-12-15 .. 2027-01-14


class AutoClosingTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="defterdar_autoclose_"))
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.tmp / "defterdar.json"),
            patch.object(storage, "BACKUPS_DIR", self.tmp / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp / "closings"),
        ]
        for p in self.patchers:
            p.start()
        clock = patch.object(accounting, "datetime", wraps=datetime)
        self.clock = clock.start()
        self.clock.now.return_value = NOW
        self.patchers.append(clock)

    def tearDown(self):
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp, ignore_errors=True)

    def _ledger(self, **fields):
        ledger = storage.ensure_defaults({})
        ledger.update(fields)
        return ledger

    def _ends(self):
        return sorted(c["cycle_end"] for c in storage.load_all_closings())

    def test_finished_cycle_is_sealed_without_opening_the_screen(self):
        ledger = self._ledger(expenses=[
            {"id": "a", "date": "2026-10-20", "total_price": 80.0, "expense_scope": "ortak", "payment_method": "Nakit"},
        ])
        sealed = accounting.seal_missing_closings(ledger, NOW)
        self.assertEqual(sealed, ["2026-11-14"])
        closing = storage.load_all_closings()[0]
        self.assertEqual(closing["cycle_total"], 80.0)

    def test_bank_deduction_only_cycle_is_sealed(self):
        ledger = self._ledger(bank_deductions=[{"id": "d", "date": "2026-11-20", "amount": 150.0}])
        accounting.seal_missing_closings(ledger, NOW)
        self.assertEqual(self._ends(), ["2026-12-14"])
        self.assertEqual(storage.load_all_closings()[0]["cycle_deductions"], 150.0)

    def test_current_cycle_and_empty_cycles_are_not_sealed(self):
        ledger = self._ledger(expenses=[
            {"id": "a", "date": "2026-12-16", "total_price": 10.0, "expense_scope": "ortak", "payment_method": "Nakit"},
        ])
        self.assertEqual(accounting.seal_missing_closings(ledger, NOW), [])
        self.assertEqual(self._ends(), [])

    def test_existing_closing_is_not_overwritten(self):
        ledger = self._ledger(incomes=[{"id": "i", "date": "2026-11-20", "amount": 100.0}])
        accounting.seal_missing_closings(ledger, NOW)
        ledger["incomes"][0]["amount"] = 999.0
        self.assertEqual(accounting.seal_missing_closings(ledger, NOW), [])
        self.assertEqual(storage.load_all_closings()[0]["cycle_income"], 100.0)

    def test_setting_off_disables_sealing(self):
        ledger = self._ledger(incomes=[{"id": "i", "date": "2026-11-20", "amount": 100.0}])
        ledger["settings"]["auto_closing_snapshot"] = False
        self.assertEqual(accounting.seal_missing_closings(ledger, NOW), [])

    def test_server_startup_seals_missed_cycles(self):
        ledger = self._ledger(bank_deductions=[{"id": "d", "date": "2026-10-20", "amount": 40.0}])
        storage.save_ledger(ledger)
        defterdar_app._seal_closings_on_startup()
        self.assertEqual(self._ends(), ["2026-11-14"])


if __name__ == "__main__":
    unittest.main()
