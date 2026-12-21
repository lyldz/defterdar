"""Tarih tek biçime (YYYY-AA-GG) zorunlu: sıfırsız tarih düzelir, saatli tarihte saat atılır, eski kayıtlar çalışır."""
import json
import shutil
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from fastapi import HTTPException

import accounting
import app as defterdar_app
import storage
from rules import normalize_iso_date


class NormalizeFunctionTests(unittest.TestCase):
    def test_formats(self):
        self.assertEqual(normalize_iso_date("2026-12-05"), "2026-12-05")
        self.assertEqual(normalize_iso_date("2026-12-5"), "2026-12-05")
        self.assertEqual(normalize_iso_date("2026-1-2"), "2026-01-02")
        self.assertEqual(normalize_iso_date("2026-12-14T10:00:00"), "2026-12-14")
        self.assertEqual(normalize_iso_date("2026-12-14 10:00"), "2026-12-14")
        for bad in ("", None, "14.12.2026", "2026/12/14", "2026-13-01", "2026-02-30", "abc", 5):
            self.assertIsNone(normalize_iso_date(bad), bad)


class DateNormalizationTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_date_test_"))
        self.data_file = self.tmp_dir / "defterdar.json"
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.data_file),
            patch.object(storage, "BACKUPS_DIR", self.tmp_dir / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp_dir / "closings"),
        ]
        for p in self.patchers:
            p.start()
        ledger = storage.ensure_defaults({})
        ledger["settings"]["cycle_start_day"] = 15
        storage.save_ledger(ledger)

    def tearDown(self):
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _add(self, date, price=99.0):
        return defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(date=date, merchant="Bakkal", item_name="Ürün",
                                            category="Market", unit_price=price),
            user_id="user_1")["item"]

    def _cycle_total(self, start):
        s = accounting.compute_summary(storage.load_ledger(), selected_cycle_start=start, viewer_user_id="user_1")[1]
        return s["cycle_total"]

    def test_unpadded_date_saved_padded_and_lands_in_right_cycle(self):
        item = self._add("2026-12-5")
        self.assertEqual(item["date"], "2026-12-05")
        self.assertEqual(self._cycle_total("2026-11-15"), 99.0)   # 5 Aralık → Kasım 15 dönemi
        self.assertEqual(self._cycle_total("2026-12-15"), 0.0)    # 15 Aralık dönemine düşmez

    def test_datetime_counts_on_its_day(self):
        item = self._add("2026-12-14T10:00:00")
        self.assertEqual(item["date"], "2026-12-14")
        self.assertEqual(self._cycle_total("2026-11-15"), 99.0)

    def test_garbage_date_rejected(self):
        for bad in ("14.12.2026", "2026-13-40", "yarın"):
            with self.assertRaises(HTTPException) as ctx:
                self._add(bad)
            self.assertEqual(ctx.exception.status_code, 422)

    def test_income_deduction_update_normalized(self):
        inc = defterdar_app.add_income(
            defterdar_app.IncomeCreate(date="2026-11-3", title="Prim", amount=10.0), user_id="user_1")["item"]
        self.assertEqual(inc["date"], "2026-11-03")
        ded = defterdar_app.add_bank_deduction(
            defterdar_app.BankDeductionCreate(date="2026-11-4T08:00:00", title="K", amount=5.0), user_id="user_1")["item"]
        self.assertEqual(ded["date"], "2026-11-04")
        upd = defterdar_app.update_income(
            inc["id"], defterdar_app.IncomeUpdate(date="2026-11-9"), user_id="user_1")["item"]
        self.assertEqual(upd["date"], "2026-11-09")

    def test_old_loose_records_are_fixed_on_load_and_proper_ones_untouched(self):
        ledger = storage.load_ledger()
        ledger["expenses"] = [
            {"id": "e1", "date": "2026-12-5", "merchant": "A", "item_name": "x", "category": "Market",
             "quantity": 1, "unit_price": 40, "total_price": 40, "payment_method": "Nakit", "expense_scope": "ortak"},
            {"id": "e2", "date": "2026-12-20", "merchant": "A", "item_name": "y", "category": "Market",
             "quantity": 1, "unit_price": 10, "total_price": 10, "payment_method": "Nakit", "expense_scope": "ortak"},
            {"id": "e3", "date": "bozuk", "merchant": "A", "item_name": "z", "category": "Market",
             "quantity": 1, "unit_price": 1, "total_price": 1, "payment_method": "Nakit", "expense_scope": "ortak"},
        ]
        # normalize'ı atlamak için dosyaya doğrudan yaz
        self.data_file.write_text(json.dumps(ledger, ensure_ascii=False), encoding="utf-8")
        loaded = storage.load_ledger()
        dates = {e["id"]: e["date"] for e in loaded["expenses"]}
        self.assertEqual(dates, {"e1": "2026-12-05", "e2": "2026-12-20", "e3": "bozuk"})
        self.assertEqual(self._cycle_total("2026-11-15"), 40.0)

    def test_bulk_receipt_and_item_dates_normalized(self):
        res = defterdar_app.add_bulk_receipt(
            defterdar_app.BulkReceiptCreate(
                date="2026-12-5", merchant="Market",
                items=[defterdar_app.BulkReceiptItemCreate(item_name="Süt", unit_price=25.0),
                       defterdar_app.BulkReceiptItemCreate(item_name="Ekmek", unit_price=10.0, date="2026-12-6T09:00:00")]),
            user_id="user_1")
        led = storage.load_ledger()
        self.assertEqual(sorted(e["date"] for e in led["expenses"]), ["2026-12-05", "2026-12-06"])
        self.assertEqual(res["status"], "ok")

    def test_compute_summary_handles_unnormalized_in_memory_ledger(self):
        ledger = storage.load_ledger()
        ledger["expenses"] = [{"id": "e1", "date": "2026-12-14T10:00:00", "merchant": "A", "item_name": "x",
                               "category": "Market", "quantity": 1, "unit_price": 25, "total_price": 25,
                               "payment_method": "Nakit", "expense_scope": "ortak"}]
        s = accounting.compute_summary(ledger, selected_cycle_start="2026-11-15", viewer_user_id="user_1")[1]
        self.assertEqual(s["cycle_total"], 25.0)


if __name__ == "__main__":
    unittest.main()
