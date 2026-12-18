import copy
import unittest
from datetime import datetime
from unittest.mock import patch

import accounting
import storage


class CycleTests(unittest.TestCase):
    def test_boundaries_and_short_months(self):
        cases = [
            (datetime(2026, 12, 14, 23, 59), "2026-11-15", "2026-12-14"),
            (datetime(2026, 12, 15), "2026-12-15", "2027-01-14"),
            (datetime(2027, 1, 14, 23, 59), "2026-12-15", "2027-01-14"),
            (datetime(2027, 1, 15), "2027-01-15", "2027-02-14"),
        ]
        for now, start, end in cases:
            with self.subTest(now=now):
                self.assertEqual(accounting.get_15_to_14_cycle(now)[:2], (start, end))
        self.assertEqual(
            accounting.get_15_to_14_cycle(datetime(2028, 2, 29), 31)[:2],
            ("2028-02-29", "2028-03-30"),
        )

    def test_selected_summary_preserves_records_and_income_only_periods(self):
        ledger = storage.ensure_defaults({})
        ledger["settings"]["auto_closing_snapshot"] = False
        ledger["expenses"] = [
            {"id": str(i), "date": date, "total_price": amount, "expense_scope": "ortak"}
            for i, (date, amount) in enumerate([
                ("2008-01-01", 100), ("2026-12-14", 10),
                ("2026-12-15", 20), ("2027-01-14", 30),
                ("2027-01-15", 40), ("2036-01-01", 200),
            ])
        ]
        ledger["incomes"] = [{"date": "2025-03-01", "amount": 7}, {"date": "2026-12-15", "amount": 100}]
        ledger["bank_deductions"] = [{"date": "2026-12-14", "amount": 3}, {"date": "2027-01-14", "amount": 5}]
        original = copy.deepcopy(ledger)
        with patch.object(accounting, "datetime", wraps=datetime) as clock, \
             patch.object(accounting, "load_all_closings", return_value=[]):
            clock.now.return_value = datetime(2026, 12, 17, 12)
            safe, current = accounting.compute_summary(ledger)
            _, previous = accounting.compute_summary(ledger, selected_cycle_start="2026-11-15")
            _, income_only = accounting.compute_summary(ledger, selected_cycle_start="2025-02-15")
            _, restricted = accounting.compute_summary(ledger, viewer_user_id="user_2")
        self.assertEqual((current["cycle_start"], current["cycle_end"]), ("2026-12-15", "2027-01-14"))
        self.assertEqual((current["cycle_total"], current["cycle_income"], current["cycle_deductions"]), (50, 100, 5))
        self.assertEqual((previous["cycle_total"], previous["cycle_deductions"]), (10, 3))
        self.assertEqual(income_only["cycle_income"], 7)
        starts = {c["start"] for c in current["available_cycles"]}
        self.assertTrue({"2007-12-15", "2035-12-15", "2025-02-15"} <= starts)
        self.assertNotIn("2025-02-15", {c["start"] for c in restricted["available_cycles"]})
        self.assertEqual(len(safe["expenses"]), 6)
        self.assertEqual(ledger, original)
