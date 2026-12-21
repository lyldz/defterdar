"""paid_by yalnız tanımlı kullanıcılardan biri olabilir; mahsuplaşma borcu aşamaz; eski geçersiz kayıtlar okunur."""
import json
import shutil
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from unittest.mock import patch

from fastapi import HTTPException

import accounting
import app as defterdar_app
import storage


class PaidByValidationTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_paidby_test_"))
        self.data_file = self.tmp_dir / "defterdar.json"
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.data_file),
            patch.object(storage, "BACKUPS_DIR", self.tmp_dir / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp_dir / "closings"),
        ]
        for p in self.patchers:
            p.start()
        ledger = storage.ensure_defaults({})
        for u in ledger["settings"]["users"]:
            if u["id"] == "user_2":
                u["enabled"] = True
        storage.save_ledger(ledger)
        self.today = datetime.now().date().isoformat()
        self.cycle_start = accounting.get_15_to_14_cycle(datetime.now())[0]

    def tearDown(self):
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _add(self, paid_by, price=100.0):
        return defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(
                date=self.today, merchant="Market", item_name="Erzak", category="Market",
                expense_scope="ortak", paid_by=paid_by, payment_method="Nakit", unit_price=price),
            user_id="user_1")["item"]

    def _settlement_view(self):
        s = accounting.compute_summary(storage.load_ledger(), viewer_user_id="user_1")[1]
        return s

    def test_invalid_paid_by_rejected_on_add_update_and_bulk(self):
        with self.assertRaises(HTTPException) as ctx:
            self._add("Ali")
        self.assertEqual(ctx.exception.status_code, 422)
        self.assertEqual(storage.load_ledger()["expenses"], [])

        ok = self._add("user_2")
        self.assertEqual(ok["paid_by"], "user_2")
        with self.assertRaises(HTTPException) as ctx:
            defterdar_app.update_expense(
                ok["id"], defterdar_app.ExpenseItemUpdate(paid_by="Ali"), user_id="user_1")
        self.assertEqual(ctx.exception.status_code, 422)
        self.assertEqual(storage.load_ledger()["expenses"][0]["paid_by"], "user_2")

        for payload in (
            defterdar_app.BulkReceiptCreate(
                date=self.today, merchant="M", paid_by="Ali",
                items=[defterdar_app.BulkReceiptItemCreate(item_name="Süt", unit_price=5.0)]),
            defterdar_app.BulkReceiptCreate(
                date=self.today, merchant="M",
                items=[defterdar_app.BulkReceiptItemCreate(item_name="Süt", unit_price=5.0, paid_by="Ali")]),
        ):
            with self.assertRaises(HTTPException) as ctx:
                defterdar_app.add_bulk_receipt(payload, user_id="user_1")
            self.assertEqual(ctx.exception.status_code, 422)
        self.assertEqual(len(storage.load_ledger()["expenses"]), 1)

    def test_empty_paid_by_still_defaults(self):
        self.assertEqual(self._add(None)["paid_by"], "user_1")
        self.assertEqual(self._add("")["paid_by"], "user_1")

    def test_legacy_invalid_paid_by_is_readable_and_totals_match(self):
        """Eski kayıttaki 'Ali' bozulmadan okunur; ortak toplam ile hesaplaşma toplamı eşit kalır."""
        self._add("user_1", 100.0)
        self._add("user_2", 100.0)
        ledger = storage.load_ledger()
        ledger["expenses"].append({
            "id": "exp_legacy", "date": self.today, "merchant": "Eski", "item_name": "x", "category": "Market",
            "quantity": 1, "unit_price": 40.0, "total_price": 40.0, "payment_method": "Nakit",
            "expense_scope": "ortak", "paid_by": "Ali"})
        self.data_file.write_text(json.dumps(ledger, ensure_ascii=False), encoding="utf-8")
        summary = self._settlement_view()
        stl = summary["settlement"]
        self.assertEqual(summary["cycle_ortak_total"], 240.0)
        self.assertEqual(stl["total_shared"], 240.0)
        self.assertEqual(stl["user_1_paid"] + stl["user_2_paid"], summary["cycle_ortak_total"])
        # Kayıt silinmedi / değiştirilmedi
        self.assertEqual(storage.load_ledger()["expenses"][-1]["paid_by"], "Ali")

    def test_settlement_cannot_exceed_debt(self):
        self._add("user_1", 200.0)  # 2. kullanıcı 100 ₺ borçlu
        def settle(amount, frm="user_2", to="user_1"):
            return defterdar_app.add_settlement(
                defterdar_app.SettlementCreate(
                    cycle_start=self.cycle_start, amount=amount, from_user=frm, to_user=to),
                user_id="user_1")
        with self.assertRaises(HTTPException) as ctx:
            settle(100.01)
        self.assertEqual(ctx.exception.status_code, 422)
        with self.assertRaises(HTTPException):
            settle(10.0, "user_1", "user_2")  # ters yön: o yönde borç yok
        self.assertEqual(storage.load_ledger().get("settlements", []), [])

        res = settle(60.0)
        self.assertEqual(res["summary"]["settlement"]["net_balance"], 40.0)
        with self.assertRaises(HTTPException):
            settle(40.01)  # kalan borcu aşar
        res = settle(40.0)
        self.assertEqual(res["summary"]["settlement"]["net_balance"], 0.0)
        with self.assertRaises(HTTPException):
            settle(1.0)  # borç kalmadı


if __name__ == "__main__":
    unittest.main()
