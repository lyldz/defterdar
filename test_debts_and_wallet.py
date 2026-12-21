"""H4 — Kredi kartı/borç silmede geçmiş ödeme koruması ve altın/döviz borç ödemelerinin cüzdan etkisi testleri."""

import copy
import shutil
import tempfile
import unittest
from datetime import date
from pathlib import Path
from unittest.mock import patch

import accounting
import app as defterdar_app
import storage


class DebtsAndWalletTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_h4_test_"))
        self.data_file = self.tmp_dir / "defterdar.json"
        self.backups_dir = self.tmp_dir / "backups"
        self.closings_dir = self.tmp_dir / "closings"
        self.uploads_dir = self.tmp_dir / "uploads"
        for d in (self.backups_dir, self.closings_dir, self.uploads_dir):
            d.mkdir(parents=True, exist_ok=True)
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.data_file),
            patch.object(storage, "BACKUPS_DIR", self.backups_dir),
            patch.object(storage, "CLOSINGS_DIR", self.closings_dir),
            patch.object(storage, "UPLOADS_DIR", self.uploads_dir),
            patch.object(defterdar_app, "DATA_FILE", self.data_file),
            patch.object(defterdar_app, "CLOSINGS_DIR", self.closings_dir),
            patch.object(defterdar_app, "UPLOADS_DIR", self.uploads_dir),
        ]
        for p in self.patchers:
            p.start()
        defterdar_app.ACTIVE_SESSIONS.clear()
        self.today = date.today().isoformat()

    def tearDown(self):
        defterdar_app.ACTIVE_SESSIONS.clear()
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _init_ledger(self, opening_balance: float = 10000.0, gold_prices=None):
        ledger = storage.ensure_defaults({})
        ledger["settings"]["opening_balance"] = opening_balance
        if gold_prices:
            ledger["settings"].setdefault("gold_prices", {}).update(gold_prices)
        storage.save_ledger(ledger)
        return ledger

    def test_delete_credit_card_preserves_past_payments_in_wallet(self):
        """Kredi kartı silinince geçmiş ödemeleri cüzdan bakiyesine geri dönmemeli."""
        self._init_ledger(opening_balance=10000.0)
        created = defterdar_app.add_credit_card(
            defterdar_app.CreditCardCreate(
                card_name="Test Kart",
                bank_name="Test Banka",
                statement_debt=5000.0,
                min_payment=1000.0,
                due_date=self.today,
                paid_amount=0.0,
            ),
            user_id="user_1",
        )
        card_id = created["item"]["id"]

        paid_res = defterdar_app.pay_credit_card(
            card_id,
            defterdar_app.DebtPaymentInput(amount=2000.0, date=self.today, notes="Kısmi ödeme"),
            user_id="user_1",
        )
        self.assertEqual(paid_res["summary"]["wallet"]["wallet_balance"], 8000.0)
        self.assertEqual(paid_res["summary"]["total_cc_debt"], 3000.0)

        del_res = defterdar_app.delete_credit_card(card_id, user_id="user_1")
        self.assertEqual(del_res["summary"]["total_cc_debt"], 0.0)
        self.assertEqual(del_res["summary"]["wallet"]["wallet_balance"], 8000.0)
        self.assertEqual(del_res["summary"]["wallet"]["total_cash_outflow"], 2000.0)

        # Kayıt gerçekten silinmiş olmalı, bakiye tekrar yüklendiğinde de korunmalı
        reloaded = storage.load_ledger()
        self.assertEqual(reloaded["credit_cards"], [])
        _, summary_after = accounting.compute_summary(reloaded, viewer_user_id="user_1")
        self.assertEqual(summary_after["wallet"]["wallet_balance"], 8000.0)

    def test_delete_try_hand_debt_preserves_past_payments_in_wallet(self):
        """TL elden borç silinince geçmiş ödemeleri cüzdan bakiyesine geri dönmemeli."""
        self._init_ledger(opening_balance=10000.0)
        created = defterdar_app.add_hand_debt(
            defterdar_app.HandDebtCreate(
                subtab="Elden Borç",
                creditor="Örnek Alacaklı",
                asset_type="TRY",
                asset_label="TL",
                borrowed_amount=3000.0,
                paid_amount=0.0,
                borrow_date=self.today,
            ),
            user_id="user_1",
        )
        debt_id = created["item"]["id"]

        paid_res = defterdar_app.pay_hand_debt(
            debt_id,
            defterdar_app.DebtPaymentInput(amount=1200.0, date=self.today, notes="İlk taksit"),
            user_id="user_1",
        )
        self.assertEqual(paid_res["summary"]["wallet"]["wallet_balance"], 8800.0)

        del_res = defterdar_app.delete_hand_debt(debt_id, user_id="user_1")
        self.assertEqual(del_res["summary"]["hand_debt_total_tl"], 0.0)
        self.assertEqual(del_res["summary"]["wallet"]["wallet_balance"], 8800.0)
        self.assertEqual(del_res["summary"]["wallet"]["total_cash_outflow"], 1200.0)

    def test_delete_unpaid_card_and_debt_creates_no_outflow(self):
        """Ödeme yapılmamış kart/borç silinince bakiye değişmemeli ve arşiv kaydı oluşmamalı."""
        self._init_ledger(opening_balance=10000.0)
        cc = defterdar_app.add_credit_card(
            defterdar_app.CreditCardCreate(
                card_name="Boş Kart",
                bank_name="Banka",
                statement_debt=1000.0,
            ),
            user_id="user_1",
        )
        del_cc = defterdar_app.delete_credit_card(cc["item"]["id"], user_id="user_1")
        self.assertEqual(del_cc["summary"]["wallet"]["wallet_balance"], 10000.0)
        self.assertEqual(storage.load_ledger().get("archived_debt_payments", []), [])

    def test_gold_and_fx_payment_records_tl_and_deducts_stably_from_wallet(self):
        """Altın ve döviz borcu ödemesi TL karşılığını kaydedip cüzdandan sabit düşmeli, kur değişince oynamamalı."""
        self._init_ledger(
            opening_balance=50000.0,
            gold_prices={"gram_24": 6000.0, "usd": 50.0},
        )
        gold_debt = defterdar_app.add_hand_debt(
            defterdar_app.HandDebtCreate(
                subtab="Altın Borcu",
                creditor="Alacaklı A",
                asset_type="gram_24",
                asset_label="24 Ayar Gram Altın",
                borrowed_amount=5.0,
                paid_amount=0.0,
                borrow_date=self.today,
            ),
            user_id="user_1",
        )
        gold_id = gold_debt["item"]["id"]

        fx_debt = defterdar_app.add_hand_debt(
            defterdar_app.HandDebtCreate(
                subtab="Döviz Borcu",
                creditor="Alacaklı B",
                asset_type="usd",
                asset_label="ABD Doları",
                borrowed_amount=200.0,
                paid_amount=0.0,
                borrow_date=self.today,
            ),
            user_id="user_1",
        )
        fx_id = fx_debt["item"]["id"]

        # 1) Altın ödemesi: tl_amount verilmezse ödeme anındaki kurdan (6000 * 2 = 12000) kaydedilir
        res_gold = defterdar_app.pay_hand_debt(
            gold_id,
            defterdar_app.DebtPaymentInput(amount=2.0, date=self.today, notes="2 gr ödendi"),
            user_id="user_1",
        )
        self.assertEqual(res_gold["item"]["payments"][0]["tl_amount"], 12000.0)
        self.assertEqual(res_gold["summary"]["wallet"]["wallet_balance"], 38000.0)

        # 2) Döviz ödemesi: açık tl_amount verilirse o tutar kaydedilir
        res_fx = defterdar_app.pay_hand_debt(
            fx_id,
            defterdar_app.DebtPaymentInput(amount=100.0, date=self.today, notes="100 USD", tl_amount=5100.0),
            user_id="user_1",
        )
        self.assertEqual(res_fx["item"]["payments"][0]["tl_amount"], 5100.0)
        self.assertEqual(res_fx["summary"]["wallet"]["wallet_balance"], 32900.0)

        # 3) Kurlar yükselse bile cüzdan bakiyesi sabit kalmalı
        ledger = storage.load_ledger()
        ledger["settings"]["gold_prices"]["gram_24"] = 9000.0
        ledger["settings"]["gold_prices"]["usd"] = 80.0
        storage.save_ledger(ledger)
        _, summary_after_rate = accounting.compute_summary(ledger, viewer_user_id="user_1")
        self.assertEqual(summary_after_rate["wallet"]["wallet_balance"], 32900.0)

        # 4) Altın borcu silinse bile geçmiş 12.000 TL ödeme cüzdan bakiyesinden geri dönmemeli
        del_gold = defterdar_app.delete_hand_debt(gold_id, user_id="user_1")
        self.assertEqual(del_gold["summary"]["wallet"]["wallet_balance"], 32900.0)

    def test_legacy_gold_payment_without_tl_amount_is_not_estimated_and_not_mutated(self):
        """tl_amount olmayan eski altın borcu ödemesi güncel kurla tahmin edilmemeli ve kayıt dönüştürülmemeli."""
        ledger = storage.ensure_defaults({})
        ledger["settings"]["opening_balance"] = 30000.0
        ledger["settings"].setdefault("gold_prices", {})["gram_24"] = 6000.0
        ledger["expenses"] = [
            {
                "id": "exp_tas_1",
                "date": self.today,
                "merchant": "Taş Ocağı",
                "item_name": "Taş Ocağı Yemek Parası",
                "category": "Taş Ocağı Yemek Parası",
                "expense_scope": "sahsi",
                "payment_method": "Nakit / Banka Hesabı",
                "is_tas_ocagi": True,
                "total_price": 1500.0,
            }
        ]
        ledger["hand_debts"] = [
            {
                "id": "hd_legacy_gold",
                "subtab": "Altın Borcu",
                "creditor": "Örnek",
                "asset_type": "gram_24",
                "asset_label": "24 Ayar Gram Altın",
                "borrowed_amount": 3.0,
                "paid_amount": 1.0,
                "remaining_amount": 2.0,
                "borrow_date": "2026-09-01",
                "due_date": "",
                "notes": "",
                "payments": [
                    {"date": "2026-10-01", "amount": 1.0, "notes": "Eski ödeme"}
                ],
            },
            {
                "id": "hd_legacy_try",
                "subtab": "Elden Borç",
                "creditor": "Örnek 2",
                "asset_type": "TRY",
                "asset_label": "TL",
                "borrowed_amount": 2000.0,
                "paid_amount": 500.0,
                "remaining_amount": 1500.0,
                "borrow_date": "2026-09-01",
                "due_date": "",
                "notes": "",
                "payments": [],
            },
        ]
        snapshot_before = copy.deepcopy(ledger)

        _, summary_1 = accounting.compute_summary(ledger, viewer_user_id="user_1")
        # 30000 - 1500 (nakit harcama) - 500 (TL borç ödemesi) = 28000; eski altın ödemesi tahmin edilmez
        self.assertEqual(summary_1["wallet"]["wallet_balance"], 28000.0)
        self.assertEqual(ledger, snapshot_before)

        # Kur değişince bakiye oynamamalı
        ledger["settings"]["gold_prices"]["gram_24"] = 9500.0
        _, summary_2 = accounting.compute_summary(ledger, viewer_user_id="user_1")
        self.assertEqual(summary_2["wallet"]["wallet_balance"], 28000.0)

    def test_restricted_user2_does_not_see_archived_debt_payments(self):
        """2. kullanıcı cüzdan ve arşivlenmiş borç ödemelerini görmemeli."""
        self._init_ledger(opening_balance=10000.0)
        cc = defterdar_app.add_credit_card(
            defterdar_app.CreditCardCreate(
                card_name="Kart",
                bank_name="Banka",
                statement_debt=2000.0,
                paid_amount=500.0,
            ),
            user_id="user_1",
        )
        defterdar_app.delete_credit_card(cc["item"]["id"], user_id="user_1")
        reloaded = storage.load_ledger()
        safe_ledger, summary = accounting.compute_summary(reloaded, viewer_user_id="user_2")
        self.assertEqual(summary["wallet"]["wallet_balance"], 0.0)
        self.assertEqual(summary["wallet"]["total_cash_outflow"], 0.0)
        self.assertNotIn("archived_debt_payments", safe_ledger)

    def _paid_card(self, statement=5000.0, paid=5000.0):
        created = defterdar_app.add_credit_card(
            defterdar_app.CreditCardCreate(
                card_name="Ekstre Kart", bank_name="Banka",
                statement_debt=statement, min_payment=500.0, due_date=self.today,
            ),
            user_id="user_1",
        )
        card_id = created["item"]["id"]
        defterdar_app.pay_credit_card(
            card_id, defterdar_app.DebtPaymentInput(amount=paid, date=self.today), user_id="user_1")
        return card_id

    def test_new_statement_archives_old_payments_keeps_wallet(self):
        """Ekstre 5.000 ödendi; yeni ekstre 6.000 -> kalan borç 6.000, kasa aynı."""
        self._init_ledger(opening_balance=10000.0)
        card_id = self._paid_card()
        res = defterdar_app.update_credit_card(
            card_id, defterdar_app.CreditCardUpdate(statement_debt=6000.0, new_statement=True), user_id="user_1")
        self.assertEqual(res["item"]["remaining_debt"], 6000.0)
        self.assertEqual(res["item"]["paid_amount"], 0.0)
        self.assertEqual(res["summary"]["total_cc_debt"], 6000.0)
        self.assertEqual(res["summary"]["wallet"]["wallet_balance"], 5000.0)
        self.assertEqual(res["summary"]["wallet"]["total_cash_outflow"], 5000.0)
        arch = storage.load_ledger()["archived_debt_payments"]
        self.assertEqual(len(arch), 1)
        self.assertEqual(arch[0]["tl_amount"], 5000.0)

    def test_amount_correction_without_flag_keeps_payments(self):
        """İşaret yoksa tutar düzeltmesi ödemeleri silmez: 5.000 -> 5.200, 2.000 ödenmişti."""
        self._init_ledger(opening_balance=10000.0)
        card_id = self._paid_card(statement=5000.0, paid=2000.0)
        res = defterdar_app.update_credit_card(
            card_id, defterdar_app.CreditCardUpdate(statement_debt=5200.0), user_id="user_1")
        self.assertEqual(res["item"]["paid_amount"], 2000.0)
        self.assertEqual(res["item"]["remaining_debt"], 3200.0)
        self.assertEqual(len(res["item"]["payments"]), 1)
        self.assertFalse(storage.load_ledger().get("archived_debt_payments"))
        self.assertNotIn("new_statement", storage.load_ledger()["credit_cards"][0])

    def test_new_statement_flag_with_same_amount_still_archives(self):
        self._init_ledger(opening_balance=10000.0)
        card_id = self._paid_card(statement=5000.0, paid=5000.0)
        res = defterdar_app.update_credit_card(
            card_id, defterdar_app.CreditCardUpdate(statement_debt=5000.0, new_statement=True), user_id="user_1")
        self.assertEqual(res["item"]["paid_amount"], 0.0)
        self.assertEqual(res["item"]["remaining_debt"], 5000.0)
        self.assertEqual(len(storage.load_ledger()["archived_debt_payments"]), 1)
        self.assertEqual(res["summary"]["wallet"]["wallet_balance"], 5000.0)

    def test_same_statement_amount_keeps_payments(self):
        self._init_ledger(opening_balance=10000.0)
        card_id = self._paid_card(statement=5000.0, paid=2000.0)
        res = defterdar_app.update_credit_card(
            card_id, defterdar_app.CreditCardUpdate(statement_debt=5000.0, notes="x"), user_id="user_1")
        self.assertEqual(res["item"]["paid_amount"], 2000.0)
        self.assertEqual(res["item"]["remaining_debt"], 3000.0)
        self.assertEqual(len(res["item"]["payments"]), 1)
        self.assertFalse(storage.load_ledger().get("archived_debt_payments"))

    def test_new_statement_then_pay_only_counts_new_payments(self):
        self._init_ledger(opening_balance=10000.0)
        card_id = self._paid_card()
        defterdar_app.update_credit_card(
            card_id, defterdar_app.CreditCardUpdate(statement_debt=6000.0, new_statement=True), user_id="user_1")
        res = defterdar_app.pay_credit_card(
            card_id, defterdar_app.DebtPaymentInput(amount=1000.0, date=self.today), user_id="user_1")
        self.assertEqual(res["item"]["remaining_debt"], 5000.0)
        self.assertEqual(res["summary"]["wallet"]["wallet_balance"], 4000.0)

    def _gold_debt(self, amount=10.0):
        return defterdar_app.add_hand_debt(
            defterdar_app.HandDebtCreate(
                subtab="Altın Borcu", creditor="Alacaklı", asset_type="gram_24",
                asset_label="24 Ayar Gram Altın", borrowed_amount=amount, paid_amount=0.0,
                borrow_date=self.today,
            ),
            user_id="user_1",
        )

    def test_gold_debt_without_rate_not_counted_as_one_tl_per_unit(self):
        """Kursuz 10 gram altın borcu 10 TL olarak toplanmaz; uyarı çıkar."""
        self._init_ledger(opening_balance=1000.0)
        ledger = storage.load_ledger()
        ledger["settings"].pop("gold_prices", None)
        storage.save_ledger(ledger)
        res = self._gold_debt(10.0)
        summary = res["summary"]
        self.assertEqual(summary["hand_debt_total_tl"], 0.0)
        self.assertEqual(summary["gold_debt_total_tl"], 0.0)
        self.assertTrue(summary["fx_rate_missing"])
        self.assertEqual(len(summary["fx_rate_warnings"]), 1)
        self.assertEqual(summary["fx_rate_warnings"][0]["asset_type"], "gram_24")
        view, _ = accounting.compute_summary(storage.load_ledger(), viewer_user_id="user_1")
        item = next(h for h in view["hand_debts"] if h["id"] == res["item"]["id"])
        self.assertTrue(item["rate_missing"])
        self.assertEqual(item["remaining_tl_value"], 0.0)

    def test_zero_rate_is_treated_as_missing(self):
        self._init_ledger(gold_prices={"gram_24": 0.0})
        summary = self._gold_debt(3.0)["summary"]
        self.assertTrue(summary["fx_rate_missing"])
        self.assertEqual(summary["hand_debt_total_tl"], 0.0)

    def test_payment_without_rate_is_rejected_and_changes_nothing(self):
        """Kur yokken (TL karşılığı da yokken) ödeme sessizce kaydedilmez; açık hata döner."""
        self._init_ledger(opening_balance=1000.0)
        ledger = storage.load_ledger()
        ledger["settings"].pop("gold_prices", None)
        storage.save_ledger(ledger)
        debt_id = self._gold_debt(10.0)["item"]["id"]
        with self.assertRaises(defterdar_app.HTTPException) as ctx:
            defterdar_app.pay_hand_debt(
                debt_id, defterdar_app.DebtPaymentInput(amount=2.0, date=self.today), user_id="user_1")
        self.assertEqual(ctx.exception.status_code, 422)
        stored = storage.load_ledger()["hand_debts"][0]
        self.assertEqual(stored["paid_amount"], 0.0)
        self.assertEqual(stored["remaining_amount"], 10.0)
        self.assertFalse(stored.get("payments"))
        # TL karşılığı verilirse ödeme kaydedilir ve cüzdandan düşer
        res = defterdar_app.pay_hand_debt(
            debt_id, defterdar_app.DebtPaymentInput(amount=2.0, date=self.today, tl_amount=12000.0), user_id="user_1")
        self.assertEqual(res["item"]["payments"][0]["tl_amount"], 12000.0)
        self.assertEqual(res["summary"]["wallet"]["total_cash_outflow"], 12000.0)

    def test_with_rate_everything_works_as_before(self):
        self._init_ledger(opening_balance=50000.0, gold_prices={"gram_24": 6000.0})
        res = self._gold_debt(10.0)
        self.assertFalse(res["summary"]["fx_rate_missing"])
        self.assertEqual(res["summary"]["hand_debt_total_tl"], 60000.0)
        self.assertEqual(res["summary"]["gold_debt_total_tl"], 60000.0)
        paid = defterdar_app.pay_hand_debt(
            res["item"]["id"], defterdar_app.DebtPaymentInput(amount=2.0, date=self.today), user_id="user_1")
        self.assertEqual(paid["item"]["payments"][0]["tl_amount"], 12000.0)
        self.assertEqual(paid["summary"]["hand_debt_total_tl"], 48000.0)


if __name__ == "__main__":
    unittest.main()
