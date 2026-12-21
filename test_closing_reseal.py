"""Geçmiş döneme dokunan tüm harcama yolları arşivlenmiş kapanışı yeniden mühürler."""
import shutil
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from unittest.mock import patch

import accounting
import app as defterdar_app
import storage


class ClosingResealTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_reseal_test_"))
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.tmp_dir / "defterdar.json"),
            patch.object(storage, "BACKUPS_DIR", self.tmp_dir / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp_dir / "closings"),
        ]
        for p in self.patchers:
            p.start()
        cycle_start, _, _ = accounting.get_15_to_14_cycle(datetime.now())
        self.old_date, self.prev_end, _ = accounting.get_previous_cycle(cycle_start)

    def tearDown(self):
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _add(self, **fields):
        body = {"date": self.old_date, "merchant": "Bakkal", "item_name": "Ürün",
                "category": "Market", "unit_price": 100.0, **fields}
        return defterdar_app.add_expense(defterdar_app.ExpenseItemCreate(**body), user_id="user_1")["item"]

    def _closing(self):
        summary = defterdar_app.get_ledger(user_id="user_1")["summary"]
        return next(c for c in summary["closings_archive"] if c["cycle_end"] == self.prev_end)

    def _seed_archive(self):
        """Geçmiş döneme bir harcama ekle, sonra arşivi oluştur (100 ₺, revizyon 1)."""
        ledger = storage.load_ledger()
        ledger["settings"]["auto_closing_snapshot"] = False
        storage.save_ledger(ledger)
        item = self._add()
        ledger = storage.load_ledger()
        ledger["settings"]["auto_closing_snapshot"] = True
        storage.save_ledger(ledger)
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 100.0)
        self.assertEqual(closing.get("revision", 1), 1)
        return item, closing

    def test_adding_backdated_expense_reseals(self):
        _, initial = self._seed_archive()
        self._add(unit_price=50.0)
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 150.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)
        self.assertEqual(closing["status"], "sealed")

    def test_deleting_expense_reseals(self):
        item, initial = self._seed_archive()
        defterdar_app.delete_expense(item["id"], user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 0.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)

    def test_toggle_scope_reseals(self):
        item, initial = self._seed_archive()
        self.assertEqual(initial["cycle_ortak_total"], 100.0)
        defterdar_app.toggle_expense_scope(item["id"], user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_ortak_total"], 0.0)
        self.assertEqual(closing["cycle_sahsi_total"], 100.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)

    def test_bulk_receipt_reseals(self):
        _, initial = self._seed_archive()
        payload = defterdar_app.BulkReceiptCreate(
            date=self.old_date,
            merchant="Market",
            items=[defterdar_app.BulkReceiptItemCreate(item_name="Süt", unit_price=25.0)],
        )
        defterdar_app.add_bulk_receipt(payload, user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 125.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)

    def test_recurring_apply_reseals(self):
        _, initial = self._seed_archive()
        defterdar_app.add_recurring(
            defterdar_app.RecurringCreate(kind="expense", title="Abonelik", amount=40.0, category="Market"),
            user_id="user_1",
        )
        rec_id = storage.load_ledger()["recurring"][0]["id"]
        defterdar_app.apply_recurring(rec_id, defterdar_app.RecurringApply(date=self.old_date), user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 140.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)

    def test_recurring_income_apply_reseals(self):
        _, initial = self._seed_archive()
        defterdar_app.add_recurring(
            defterdar_app.RecurringCreate(kind="income", title="Kira", amount=300.0),
            user_id="user_1",
        )
        rec_id = storage.load_ledger()["recurring"][0]["id"]
        defterdar_app.apply_recurring(rec_id, defterdar_app.RecurringApply(date=self.old_date), user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_income"], 300.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)

    def test_aidat_pay_requests_reseal_for_payment_date(self):
        self._seed_archive()
        added = defterdar_app.add_aidat_month(
            defterdar_app.AidatCreate(month_key="2026-01", amount=500.0), user_id="user_1"
        )["item"]
        with patch.object(defterdar_app, "refresh_closing_snapshots") as refresh:
            defterdar_app.mark_aidat_paid(added["id"], user_id="user_1")
        refresh.assert_called_once()
        self.assertEqual(refresh.call_args.args[1], [datetime.now().strftime("%Y-%m-%d")])

    def test_paid_aidat_creation_reseals_backdated_cycle(self):
        _, initial = self._seed_archive()
        defterdar_app.add_aidat_month(
            defterdar_app.AidatCreate(
                month_key="2026-01", amount=500.0, status="paid", paid_date=self.old_date
            ),
            user_id="user_1",
        )
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 600.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)

    def test_income_add_update_delete_reseal(self):
        _, initial = self._seed_archive()
        rev = initial.get("revision", 1)
        inc = defterdar_app.add_income(
            defterdar_app.IncomeCreate(date=self.old_date, title="Prim", amount=200.0), user_id="user_1"
        )["item"]
        closing = self._closing()
        self.assertEqual(closing["cycle_income"], 200.0)
        self.assertEqual(closing["revision"], rev + 1)

        defterdar_app.update_income(
            inc["id"], defterdar_app.IncomeUpdate(amount=350.0), user_id="user_1"
        )
        closing = self._closing()
        self.assertEqual(closing["cycle_income"], 350.0)
        self.assertEqual(closing["revision"], rev + 2)

        defterdar_app.delete_income(inc["id"], user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_income"], 0.0)
        self.assertEqual(closing["revision"], rev + 3)

    def test_payroll_reseals(self):
        _, initial = self._seed_archive()
        defterdar_app.add_payroll_with_kmh(
            defterdar_app.PayrollWithBankDeductionCreate(
                date=self.old_date, title="Maaş", net_received=1000.0, gross_earned=1300.0,
                payroll_deduction=300.0, kmh_bank_deduction=0.0,
            ),
            user_id="user_1",
        )
        closing = self._closing()
        self.assertEqual(closing["cycle_income"], 1000.0)
        self.assertEqual(closing["revision"], initial.get("revision", 1) + 1)

    def test_settlement_reseals(self):
        _, initial = self._seed_archive()
        cycle_start = self._closing()["cycle_start"]
        ledger = storage.load_ledger()
        for u in ledger["settings"]["users"]:
            if u["id"] == "user_2":
                u["enabled"] = True  # 100 ₺ ortak harcamayı 1. kullanıcı ödedi → 2. kullanıcı 50 ₺ borçlu
        storage.save_ledger(ledger)
        with patch.object(defterdar_app, "refresh_closing_snapshots") as refresh:
            defterdar_app.add_settlement(
                defterdar_app.SettlementCreate(cycle_start=cycle_start, amount=10.0), user_id="user_1"
            )
        refresh.assert_called_once()
        self.assertIn(cycle_start, refresh.call_args.args[1])

    def test_bank_deduction_add_update_delete_reseal(self):
        _, initial = self._seed_archive()
        rev = initial.get("revision", 1)
        ded = defterdar_app.add_bank_deduction(
            defterdar_app.BankDeductionCreate(date=self.old_date, title="KMH faizi", amount=80.0),
            user_id="user_1",
        )["item"]
        closing = self._closing()
        self.assertEqual(closing["cycle_deductions"], 80.0)
        self.assertEqual(closing["revision"], rev + 1)

        defterdar_app.update_bank_deduction(
            ded["id"], defterdar_app.BankDeductionUpdate(amount=120.0), user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_deductions"], 120.0)
        self.assertEqual(closing["revision"], rev + 2)

        defterdar_app.delete_bank_deduction(ded["id"], user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_deductions"], 0.0)
        self.assertEqual(closing["revision"], rev + 3)

    def test_expense_update_moving_into_closed_cycle_reseals(self):
        _, initial = self._seed_archive()
        today = datetime.now().date().isoformat()
        moved = self._add(date=today, unit_price=70.0)
        self.assertEqual(self._closing()["cycle_total"], 100.0)
        defterdar_app.update_expense(
            moved["id"], defterdar_app.ExpenseItemUpdate(date=self.old_date), user_id="user_1")
        self.assertEqual(self._closing()["cycle_total"], 170.0)

    def test_aidat_update_and_delete_reseal(self):
        _, initial = self._seed_archive()
        rev = initial.get("revision", 1)
        aidat = defterdar_app.add_aidat_month(
            defterdar_app.AidatCreate(month_key="2026-01", amount=500.0, status="paid", paid_date=self.old_date),
            user_id="user_1",
        )["item"]
        self.assertEqual(self._closing()["cycle_total"], 600.0)
        defterdar_app.update_aidat(aidat["id"], defterdar_app.AidatUpdate(amount=700.0), user_id="user_1")
        self.assertEqual(self._closing()["cycle_total"], 800.0)
        defterdar_app.delete_aidat(aidat["id"], user_id="user_1")
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 100.0)
        self.assertEqual(closing["revision"], rev + 3)

    def test_archive_matches_live_previous_cycle_summary(self):
        """Geç girilen kayıttan sonra arşiv toplamı canlı 'önceki dönem özeti' ile aynı çıkar."""
        self._seed_archive()
        self._add(unit_price=42.0)
        defterdar_app.add_income(
            defterdar_app.IncomeCreate(date=self.old_date, title="Prim", amount=200.0), user_id="user_1")
        summary = defterdar_app.get_ledger(user_id="user_1")["summary"]
        closing = next(c for c in summary["closings_archive"] if c["cycle_end"] == self.prev_end)
        live = accounting.compute_summary(
            storage.load_ledger(), selected_cycle_start=closing["cycle_start"], viewer_user_id="user_1")[1]
        self.assertEqual(closing["cycle_total"], live["cycle_total"])
        self.assertEqual(closing["cycle_income"], live["cycle_income"])
        self.assertEqual(closing["cycle_ortak_total"], live["cycle_ortak_total"])

    def test_current_cycle_expense_does_not_reseal(self):
        _, initial = self._seed_archive()
        self._add(date=datetime.now().date().isoformat())
        closing = self._closing()
        self.assertEqual(closing["cycle_total"], 100.0)
        self.assertEqual(closing.get("revision", 1), initial.get("revision", 1))

    def test_reseal_failure_does_not_fail_the_request(self):
        item, _ = self._seed_archive()
        with patch.object(defterdar_app, "refresh_closing_snapshots", side_effect=RuntimeError("boom")):
            with self.assertLogs(level="ERROR"):
                result = defterdar_app.delete_expense(item["id"], user_id="user_1")
        self.assertEqual(result["status"], "ok")
        remaining = [e["id"] for e in storage.load_ledger()["expenses"]]
        self.assertNotIn(item["id"], remaining)


if __name__ == "__main__":
    unittest.main()
