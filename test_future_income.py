"""Tarihi gelmemiş gelir, gider ve kesinti, günü gelene kadar kalan paraya işlenmez (#44)."""
import unittest
from datetime import datetime
from unittest.mock import patch

import accounting
import storage


class FutureIncomeTests(unittest.TestCase):
    def _wallet(self, ledger, now):
        with patch.object(accounting, "datetime", wraps=datetime) as clock, \
             patch.object(accounting, "load_all_closings", return_value=[]):
            clock.now.return_value = now
            s = accounting.compute_summary(ledger)[1]
        return s["wallet"], s

    def _ledger(self, incomes):
        ledger = storage.ensure_defaults({})
        ledger["settings"]["auto_closing_snapshot"] = False
        ledger["settings"]["opening_balance"] = 100.0
        ledger["incomes"] = incomes
        return ledger

    def test_future_income_does_not_change_today_balance(self):
        base = self._wallet(self._ledger([{"id": "a", "date": "2026-12-16", "amount": 500.0}]), datetime(2026, 12, 18, 12))[0]
        with_future = self._wallet(
            self._ledger([
                {"id": "a", "date": "2026-12-16", "amount": 500.0},
                {"id": "b", "date": "2027-03-01", "amount": 1000.0},
            ]),
            datetime(2026, 12, 18, 12),
        )[0]
        self.assertEqual(base["wallet_balance"], 600.0)
        self.assertEqual(with_future["wallet_balance"], base["wallet_balance"])
        self.assertEqual(with_future["total_inflow"], 600.0)

    def test_income_joins_balance_when_its_date_arrives(self):
        ledger = self._ledger([{"id": "b", "date": "2027-03-01", "amount": 1000.0}])
        self.assertEqual(self._wallet(ledger, datetime(2027, 2, 28, 23))[0]["wallet_balance"], 100.0)
        self.assertEqual(self._wallet(ledger, datetime(2027, 3, 1, 0, 5))[0]["wallet_balance"], 1100.0)

    def test_future_cash_expense_and_deduction_wait_for_their_date(self):
        ledger = self._ledger([])
        ledger["expenses"] = [{"id": "e", "date": "2027-03-01", "total_price": 30.0, "payment_method": "Nakit"}]
        ledger["bank_deductions"] = [{"id": "d", "date": "2027-03-01", "amount": 20.0}]
        before = self._wallet(ledger, datetime(2027, 2, 28, 23))[0]
        self.assertEqual((before["wallet_balance"], before["total_cash_outflow"]), (100.0, 0.0))
        self.assertEqual(self._wallet(ledger, datetime(2027, 3, 1, 0, 5))[0]["wallet_balance"], 50.0)

    def test_total_income_field_still_lists_all_incomes(self):
        ledger = self._ledger([{"id": "b", "date": "2027-03-01", "amount": 1000.0}])
        _, summary = self._wallet(ledger, datetime(2026, 12, 18, 12))
        self.assertEqual(summary["total_income"], 1000.0)


if __name__ == "__main__":
    unittest.main()
