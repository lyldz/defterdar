"""Dönem başı uyarısı sadece 15-16'sında değil, ayar açıkken her gün gönderilir (#43)."""
import unittest
from datetime import datetime
from unittest.mock import patch

import accounting
import storage


class ClosingBannerFlagTests(unittest.TestCase):
    def _summary(self, now, enabled=True):
        ledger = storage.ensure_defaults({})
        ledger["settings"]["auto_closing_snapshot"] = False
        ledger["settings"]["show_morning_closing_banner"] = enabled
        ledger["expenses"] = [
            {"id": "a", "date": "2026-11-20", "total_price": 10.0, "expense_scope": "ortak", "payment_method": "Nakit"},
        ]
        with patch.object(accounting, "datetime", wraps=datetime) as clock, \
             patch.object(accounting, "load_all_closings", return_value=[]):
            clock.now.return_value = now
            return accounting.compute_summary(ledger)[1]

    def test_flag_is_sent_on_any_day_of_the_cycle(self):
        for day in (15, 16, 17, 25):
            with self.subTest(day=day):
                s = self._summary(datetime(2026, 12, day, 12))
                self.assertTrue(s["show_morning_closing_banner"])
                self.assertEqual(s["previous_closing"]["cycle_end"], "2026-12-14")

    def test_flag_respects_the_setting(self):
        self.assertFalse(self._summary(datetime(2026, 12, 17, 12), enabled=False)["show_morning_closing_banner"])


if __name__ == "__main__":
    unittest.main()
