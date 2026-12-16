"""Issue #17: düzenlemede kullanıcının seçtiği kategori kazanır; eklemede otomatik kural çalışır."""
import shutil
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime
from pathlib import Path
from unittest.mock import patch

import accounting
import app as defterdar_app
import storage

TAS = "Taş Ocağı Yemek Parası"
BAG = "Poşet & Ambalaj"


class CategoryEditTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_category_test_"))
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.tmp_dir / "defterdar.json"),
            patch.object(storage, "BACKUPS_DIR", self.tmp_dir / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp_dir / "closings"),
        ]
        for p in self.patchers:
            p.start()

    def tearDown(self):
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _add(self, **fields):
        body = {"date": date.today().isoformat(), "merchant": "Bakkal", "item_name": "Ürün",
                "category": "Market", "unit_price": 100.0, **fields}
        return defterdar_app.add_expense(defterdar_app.ExpenseItemCreate(**body), user_id="user_1")["item"]

    def _update(self, item_id, **fields):
        return defterdar_app.update_expense(item_id, defterdar_app.ExpenseItemUpdate(**fields), user_id="user_1")

    def _view(self, item_id):
        """Uygulamanın gördüğü hali: compute_summary kuralları okuma sırasında yeniden uygular."""
        view, summary = accounting.compute_summary(storage.load_ledger(), viewer_user_id="user_1")
        return next(e for e in view["expenses"] if e["id"] == item_id), summary

    # --- Eklemede otomatik kural aynen çalışır ---

    def test_add_expense_is_idempotent_for_concurrent_retries(self):
        request_id = "offline-retry-123"
        barrier = threading.Barrier(2)

        def retry():
            barrier.wait()
            return self._add(client_request_id=request_id)

        with ThreadPoolExecutor(max_workers=2) as executor:
            items = list(executor.map(lambda _: retry(), range(2)))
        self.assertEqual(items[0]["id"], items[1]["id"])
        self.assertEqual(len(storage.load_ledger()["expenses"]), 1)

    def test_add_bag_gets_bag_category(self):
        item = self._add(item_name="Poşet", category="Market")
        self.assertEqual((item["category"], item["is_bag"]), (BAG, True))

    def test_add_tas_ocagi_flag_gets_tas_ocagi_category(self):
        item = self._add(category="Market", is_tas_ocagi=True)
        self.assertEqual((item["category"], item["expense_scope"], item["lock_scope"]), (TAS, "sahsi", True))

    # --- Düzenlemede seçilen kategori kazanır ---

    def test_edit_tas_ocagi_category_is_kept_and_totals_follow(self):
        item = self._add(is_tas_ocagi=True)
        result = self._update(item["id"], category="Market")
        self.assertEqual(result["item"]["category"], "Market")
        self.assertFalse(result["item"]["is_tas_ocagi"])
        self.assertFalse(result["item"]["lock_scope"])
        self.assertEqual(result["item"]["expense_scope"], "sahsi")

        seen, summary = self._view(item["id"])
        self.assertEqual((seen["category"], seen["group_id"]), ("Market", "grp_food"))
        self.assertEqual(summary["tas_ocagi_all_total"], 0.0)
        self.assertEqual(summary["tas_ocagi_records"], [])
        self.assertEqual(summary["by_category"], {"Market": 100.0})

    def test_edit_bag_to_market_is_kept_even_if_name_says_bag(self):
        item = self._add(item_name="Poşet", is_bag=True)
        result = self._update(item["id"], category="Market")
        self.assertEqual((result["item"]["category"], result["item"]["is_bag"]), ("Market", False))

        seen, summary = self._view(item["id"])
        self.assertEqual((seen["category"], seen["is_bag"]), ("Market", False))
        self.assertEqual(summary["total_bag_count"], 0)

    def test_edit_keeps_category_when_name_says_tas_ocagi(self):
        item = self._add(item_name="Taş Ocağı öğle", category=TAS)
        self._update(item["id"], category="Yeme & İçme")
        seen, _ = self._view(item["id"])
        self.assertEqual((seen["category"], seen["is_tas_ocagi"]), ("Yeme & İçme", False))

    def test_later_edit_with_same_category_does_not_revert(self):
        item = self._add(item_name="Poşet")
        self._update(item["id"], category="Market")
        # Android düzenleme sayfası kategoriyi her kayıtta yeniden gönderir
        result = self._update(item["id"], category="Market", notes="tekrar kaydet")
        self.assertEqual(result["item"]["category"], "Market")

    def test_edit_back_to_tas_ocagi_restores_flag_and_lock(self):
        item = self._add(is_tas_ocagi=True)
        self._update(item["id"], category="Market")
        result = self._update(item["id"], category=TAS)
        self.assertEqual((result["item"]["is_tas_ocagi"], result["item"]["lock_scope"]), (True, True))

    def test_turning_tas_ocagi_flag_on_again_applies_the_rule(self):
        item = self._add(is_tas_ocagi=True)
        self._update(item["id"], category="Market")
        result = self._update(item["id"], is_tas_ocagi=True)
        self.assertEqual((result["item"]["category"], result["item"]["is_tas_ocagi"]), (TAS, True))

    def test_edit_without_category_change_keeps_flag(self):
        item = self._add(is_tas_ocagi=True)
        result = self._update(item["id"], category=TAS, notes="not")
        self.assertEqual((result["item"]["category"], result["item"]["is_tas_ocagi"]), (TAS, True))

    def test_chosen_category_wins_with_special_rules_disabled(self):
        item = self._add(is_tas_ocagi=True)
        ledger = storage.load_ledger()
        ledger["settings"]["enforce_special_rules"] = False
        storage.save_ledger(ledger)
        result = self._update(item["id"], category="Market")
        self.assertEqual((result["item"]["is_tas_ocagi"], result["item"]["lock_scope"]), (False, False))
        self.assertEqual(result["summary"]["tas_ocagi_all_total"], 0.0)

    def test_editing_closed_expense_reseals_archive(self):
        now = datetime.now()
        cycle_start, _, _ = accounting.get_15_to_14_cycle(now)
        _, previous_end, _ = accounting.get_previous_cycle(cycle_start)
        old_date = accounting.get_previous_cycle(cycle_start)[0]
        ledger = storage.load_ledger()
        ledger["settings"]["auto_closing_snapshot"] = False
        storage.save_ledger(ledger)
        item = self._add(date=old_date)
        ledger = storage.load_ledger()
        ledger["settings"]["auto_closing_snapshot"] = True
        storage.save_ledger(ledger)
        initial_summary = defterdar_app.get_ledger(user_id="user_1")["summary"]
        initial_closing = next(c for c in initial_summary["closings_archive"] if c["cycle_end"] == previous_end)
        self.assertEqual(initial_closing["cycle_total"], 100.0)

        self._update(item["id"], unit_price=175.0)
        updated_summary = defterdar_app.get_ledger(user_id="user_1")["summary"]
        updated_closing = next(c for c in updated_summary["closings_archive"] if c["cycle_end"] == previous_end)

        self.assertEqual(updated_closing["cycle_total"], 175.0)
        self.assertEqual(updated_closing["revision"], initial_closing["revision"] + 1)
        self.assertEqual(updated_closing["status"], "sealed")


if __name__ == "__main__":
    unittest.main()
