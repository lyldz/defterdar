"""Veri bütünlüğü: geçersiz tutarlar, bayat kapanışlar, kayıp defter dosyası, aidat ve kuruş yuvarlama."""
import asyncio
import shutil
import tempfile
import time
import unittest
import urllib.error
from datetime import datetime, timedelta
from pathlib import Path
from unittest.mock import patch

import httpx2 as httpx
from fastapi.testclient import TestClient

import accounting
import app as defterdar_app
import storage


class DataIntegrityTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="defterdar_integrity_"))
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.tmp / "defterdar.json"),
            patch.object(storage, "BACKUPS_DIR", self.tmp / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp / "closings"),
        ]
        for p in self.patchers:
            p.start()
        defterdar_app.app.dependency_overrides[defterdar_app.get_current_user_id] = lambda: "user_1"
        # Yineleme koruması oturumu kendisi okur; testte kilit kapalı = 1. kullanıcı
        ledger = storage.load_ledger()
        ledger["settings"]["lock_enabled"] = False
        storage.save_ledger(ledger)
        defterdar_app._REPLAYS.clear()
        self.client = TestClient(defterdar_app.app, raise_server_exceptions=False)
        self.today = datetime.now().strftime("%Y-%m-%d")
        self.cur_start = accounting.get_15_to_14_cycle()[0]
        self.prev_start = accounting.get_previous_cycle(self.cur_start)[0]
        self.older_start = accounting.get_previous_cycle(self.prev_start)[0]

    def tearDown(self):
        defterdar_app.app.dependency_overrides.pop(defterdar_app.get_current_user_id, None)
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp, ignore_errors=True)

    def _expense(self, date=None, price=100.0, **extra):
        body = {"date": date or self.today, "merchant": "Bakkal", "item_name": "Ürün", "category": "Market",
                "unit_price": price, "payment_method": "Nakit", **extra}
        res = self.client.post("/api/expenses", json=body)
        self.assertEqual(res.status_code, 200, res.text)
        return res.json()["item"]

    def _state(self, cycle_start=None):
        res = self.client.get("/api/ledger", params={"cycle_start": cycle_start} if cycle_start else None)
        self.assertEqual(res.status_code, 200, res.text)
        return res.json()

    # --- Geçersiz tutarlar ---

    def test_non_finite_and_absurd_amounts_are_rejected_and_ledger_stays_readable(self):
        cases = (
            ("POST", "/api/expenses", '{"date":"%s","merchant":"X","item_name":"y","category":"Market","unit_price":%s}'),
            ("POST", "/api/incomes", '{"date":"%s","title":"g","amount":%s}'),
            ("POST", "/api/custom-entries", '{"tab_name":"a","date":"%s","title":"g","amount":%s}'),
            ("POST", "/api/receipts/bulk", '{"date":"%s","merchant":"X","items":[{"item_name":"y","unit_price":%s}]}'),
        )
        for value in ("Infinity", "-Infinity", "NaN", "1e308", "1e13"):
            for method, path, body in cases:
                with self.subTest(path=path, value=value):
                    res = self.client.request(method, path, content=body % (self.today, value),
                                              headers={"content-type": "application/json"})
                    self.assertEqual(res.status_code, 422, res.text)
                    self.assertIsInstance(res.json()["detail"], str)
            res = self.client.put("/api/budgets", content='{"budgets":{"grp_food":%s}}' % value,
                                  headers={"content-type": "application/json"})
            self.assertEqual(res.status_code, 422, res.text)
        # Tek tek geçerli görünen miktar × fiyat da sınırı aşamaz
        res = self.client.post("/api/expenses", json={"date": self.today, "merchant": "X", "item_name": "y",
                                                      "category": "Market", "unit_price": 1e11, "quantity": 1e11})
        self.assertEqual(res.status_code, 422, res.text)
        self.assertEqual(self._state()["ledger"]["expenses"], [])

    def test_old_record_with_null_amount_does_not_take_the_app_down(self):
        self._expense()
        ledger = storage.load_ledger()
        ledger["expenses"].append({"id": "eski", "date": self.today, "merchant": "X", "item_name": "y",
                                   "category": "Market", "total_price": None})
        ledger["incomes"].append({"id": "g", "date": self.today, "title": "g", "amount": None})
        storage.save_ledger(ledger)
        self.assertEqual(self._state()["summary"]["total_expenses_all"], 100.0)

    # --- Yinelenen istek ---

    def test_repeated_request_id_does_not_create_a_second_record(self):
        body = {"date": self.today, "title": "Prim", "amount": 100}
        same = {"X-Request-Id": "aynı-istek-1".encode().hex()}
        first = self.client.post("/api/incomes", json=body, headers=same)
        second = self.client.post("/api/incomes", json=body, headers=same)
        self.assertEqual((first.status_code, second.status_code), (200, 200))
        self.assertEqual(first.json(), second.json())
        self.assertEqual(len(storage.load_ledger()["incomes"]), 1)
        # Farklı kimlik ya da kimliksiz istek ayrı kayıttır
        self.client.post("/api/incomes", json=body, headers={"X-Request-Id": "baska-istek"})
        self.client.post("/api/incomes", json=body)
        self.assertEqual(len(storage.load_ledger()["incomes"]), 3)

    def test_simultaneous_repeats_create_one_record(self):
        body = {"date": self.today, "title": "Prim", "amount": 100}
        real_save = defterdar_app.save_ledger

        def slow_save(ledger):
            time.sleep(0.2)
            real_save(ledger)

        async def send_both():
            transport = httpx.ASGITransport(app=defterdar_app.app)
            async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
                return await asyncio.gather(*(
                    client.post("/api/incomes", json=body, headers={"X-Request-Id": "cift-dokunma"}) for _ in range(2)
                ))

        with patch.object(defterdar_app, "save_ledger", side_effect=slow_save):
            replies = asyncio.run(send_both())
        self.assertEqual([r.status_code for r in replies], [200, 200])
        self.assertEqual(len(storage.load_ledger()["incomes"]), 1)

    def test_failed_request_can_be_retried_and_closed_session_gets_no_stored_reply(self):
        headers = {"X-Request-Id": "tekrar-dene"}
        body = {"date": "yanlış", "title": "Prim", "amount": 100}
        self.assertEqual(self.client.post("/api/incomes", json=body, headers=headers).status_code, 422)
        body["date"] = self.today
        self.assertEqual(self.client.post("/api/incomes", json=body, headers=headers).status_code, 200)

        ledger = storage.load_ledger()
        ledger["settings"]["lock_enabled"] = True
        storage.save_ledger(ledger)
        defterdar_app.app.dependency_overrides.pop(defterdar_app.get_current_user_id)
        self.assertEqual(self.client.post("/api/incomes", json=body, headers=headers).status_code, 401)

    # --- Kuruş yuvarlama ---

    def test_line_total_rounds_half_kurus_up(self):
        self.assertEqual(self._expense(price=12.35, quantity=1.5)["total_price"], 18.53)   # 18,525
        self.assertEqual(self._expense(price=0.335, quantity=3)["total_price"], 1.01)      # 1,005
        self.assertEqual(self._expense(price=-12.35, quantity=1.5)["total_price"], -18.53)  # indirim satırı

    def test_updates_store_money_with_two_decimals(self):
        inc = self.client.post("/api/incomes", json={"date": self.today, "title": "g", "amount": 10}).json()["item"]
        res = self.client.put(f"/api/incomes/{inc['id']}", json={"amount": 10.1234})
        self.assertEqual(res.json()["item"]["amount"], 10.12)

    def test_editing_total_keeps_unit_price_consistent(self):
        item = self._expense(price=100.0, quantity=2)
        res = self.client.put(f"/api/expenses/{item['id']}", json={"total_price": 300.0, "quantity": 3})
        self.assertEqual((res.json()["item"]["total_price"], res.json()["item"]["unit_price"]), (300.0, 100.0))
        res = self.client.put(f"/api/expenses/{item['id']}", json={"total_price": 150.0})
        self.assertEqual(res.json()["item"]["unit_price"], 50.0)

    # --- Kapanışlar ---

    def test_backdated_change_updates_carryover_of_later_closings(self):
        self._expense(self.older_start)
        self._expense(self.prev_start)
        self._state()
        late = self._expense(self.older_start, 500.0)
        for closing in storage.load_all_closings():
            live = self._state(closing["cycle_start"])["summary"]
            self.assertEqual(closing["carryover_balance"], live["carryover_balance"])
            self.assertEqual(closing["closing_balance"], live["closing_balance"])
        self.client.delete(f"/api/expenses/{late['id']}")
        newest = storage.load_all_closings()[0]
        self.assertEqual((newest["carryover_balance"], newest["closing_balance"]), (-100.0, -200.0))

    def test_opening_balance_change_updates_closings(self):
        self._expense(self.prev_start)
        self._state()
        self.client.put("/api/auth/settings", json={"opening_balance": 5000})
        self.assertEqual(storage.load_all_closings()[0]["closing_balance"], 4900.0)
        self.client.post("/api/settings/reset")
        self.assertEqual(storage.load_all_closings()[0]["closing_balance"], -100.0)

    def test_unreadable_closing_is_set_aside_and_rebuilt(self):
        self._expense(self.prev_start)
        self._state()
        path = next(storage.CLOSINGS_DIR.glob("closing_*.json"))
        path.write_text("{yarım", encoding="utf-8")
        with self.assertLogs("storage", level="ERROR"):
            self._state()
        self.assertEqual(storage.load_all_closings()[0]["cycle_total"], 100.0)
        self.assertEqual(len(list(storage.CLOSINGS_DIR.glob("*.corrupt"))), 1)

    def test_settlement_survives_cycle_start_day_change(self):
        self.client.put("/api/auth/settings", json={"user_2_enabled": True})
        self._expense(self.prev_start)
        res = self.client.post("/api/settlements", json={"cycle_start": self.prev_start, "amount": 50})
        self.assertEqual(res.status_code, 200, res.text)
        self.client.put("/api/auth/settings", json={"cycle_start_day": 1})
        start = accounting.get_15_to_14_cycle(datetime.strptime(self.prev_start, "%Y-%m-%d"), cycle_start_day=1)[0]
        self.assertEqual(self._state(start)["summary"]["settlement"]["net_balance"], 0.0)

    def test_meal_record_label_follows_configured_cycle(self):
        self.client.put("/api/auth/settings", json={"cycle_start_day": 1})
        self._expense(self.today, category="Taş Ocağı Yemek Parası", is_tas_ocagi=True)
        summary = self._state()["summary"]
        self.assertEqual(summary["tas_ocagi_records"][0]["cycle_label"], summary["cycle_label"])

    def test_weekly_total_is_last_seven_days_without_future(self):
        now = datetime.now()
        for offset, price in ((0, 1.0), (-6, 10.0), (-7, 100.0), (3, 1000.0)):
            self._expense((now + timedelta(days=offset)).strftime("%Y-%m-%d"), price)
        self.assertEqual(self._state()["summary"]["weekly_expenses"], 11.0)

    # --- Kayıp defter dosyası ---

    def test_missing_ledger_with_backups_is_not_replaced_by_empty_one(self):
        self._expense()
        for backup in storage.BACKUPS_DIR.glob("*.json"):
            backup.unlink()  # günlük yedek ilk değişiklikten önceki hali tutar; harcamayı içeren yedek alınsın
        self._expense()
        storage.DATA_FILE.unlink()
        self.assertEqual(self.client.get("/api/ledger").status_code, 503)
        self.assertFalse(storage.DATA_FILE.exists())
        recovery = self.client.get("/api/recovery").json()
        self.assertEqual(recovery["status"], "recovery_required")
        res = self.client.post("/api/recovery/restore", json={"backup_name": recovery["backups"][0], "pin": "0000"})
        self.assertEqual(res.status_code, 200, res.text)
        self.assertEqual(len(self._state()["ledger"]["expenses"]), 1)

    def test_first_run_still_creates_an_empty_ledger(self):
        shutil.rmtree(self.tmp)
        self.assertEqual(self._state()["ledger"]["expenses"], [])
        self.assertTrue(storage.DATA_FILE.exists())

    # --- Aidat ---

    def test_invalid_aidat_is_rejected(self):
        for body in ({"month_key": "2026-13"}, {"month_key": "abc"}, {"month_key": "2026-12", "amount": 0},
                     {"month_key": "2026-12", "amount": -5}, {"month_key": "2026-12", "status": "xyz"},
                     {"month_key": "2026-12", "status": "paid", "paid_date": "05.12.2026"}):
            with self.subTest(body=body):
                self.assertEqual(self.client.post("/api/aidat", json=body).status_code, 422)

    def test_paid_aidat_and_its_expense_stay_in_sync(self):
        res = self.client.post("/api/aidat", json={"month_key": "2026-12", "status": "paid", "paid_date": "2026-12-5"})
        aidat = res.json()["item"]
        self.assertEqual(aidat["paid_date"], "2026-12-05")
        res = self.client.put(f"/api/expenses/{aidat['expense_id']}", json={"total_price": 750, "date": "2026-12-06"})
        self.assertEqual(res.status_code, 200)
        state = self._state()
        self.assertEqual((state["ledger"]["aidat_ledger"][0]["amount"], state["ledger"]["aidat_ledger"][0]["paid_date"]),
                         (750.0, "2026-12-06"))
        self.assertEqual(state["summary"]["aidat_paid_total"], 750.0)

    def test_blank_date_cannot_erase_the_date_of_a_record(self):
        income = self.client.post("/api/incomes", json={"date": self.today, "title": "g", "amount": 10}).json()["item"]
        expense = self._expense()
        self.assertEqual(self.client.put(f"/api/incomes/{income['id']}", json={"date": ""}).status_code, 422)
        self.assertEqual(self.client.put(f"/api/expenses/{expense['id']}", json={"date": ""}).status_code, 422)
        self.assertEqual(storage.load_ledger()["incomes"][0]["date"], self.today)

    def test_blank_user_name_does_not_lock_the_ledger(self):
        old = storage.load_ledger()["settings"]["users"][0]["name"]
        res = self.client.put("/api/auth/settings", json={"user_1_name": "   ", "user_2_name": "   "})
        self.assertEqual(res.status_code, 200, res.text)
        self.assertEqual(self._state()["ledger"]["settings"]["users"][0]["name"], old)

    def test_gold_debt_created_with_a_paid_part_reduces_the_wallet_like_try(self):
        body = {"creditor": "A", "asset_type": "gram_24", "asset_label": "24 Ayar", "borrowed_amount": 10,
                "paid_amount": 2, "borrow_date": self.today}
        self.assertEqual(self.client.post("/api/hand-debts", json=body).status_code, 422)  # kur yok
        ledger = storage.load_ledger()
        ledger["settings"]["gold_prices"] = {"gram_24": 5000.0}
        storage.save_ledger(ledger)
        before = self._state()["summary"]["wallet"]["wallet_balance"]
        res = self.client.post("/api/hand-debts", json=body)
        self.assertEqual(res.status_code, 200, res.text)
        self.assertEqual(self._state()["summary"]["wallet"]["wallet_balance"], before - 10000.0)

    def test_adding_a_line_to_a_receipt_updates_the_receipt_total(self):
        self.client.post("/api/receipts/bulk", json={"date": self.today, "merchant": "X",
                                                     "items": [{"item_name": "y", "unit_price": 40}]})
        receipt_id = storage.load_ledger()["receipts"][0]["id"]
        self._expense(price=10.0, receipt_id=receipt_id)
        receipt = storage.load_ledger()["receipts"][0]
        self.assertEqual((receipt["item_count"], receipt["total_amount"]), (2, 50.0))

    def test_ledger_opens_when_closing_files_cannot_be_written(self):
        self._expense(date=self.prev_start)
        shutil.rmtree(self.tmp / "closings", ignore_errors=True)
        with patch.object(accounting, "save_closing_snapshot", side_effect=OSError("disk dolu")):
            with self.assertLogs("accounting", level="ERROR"):
                self._state()

    def test_session_expires_on_the_server_too(self):
        with patch.dict(defterdar_app.ACTIVE_SESSIONS, {"eski": "user_1", "yeni": "user_1"}, clear=True), \
                patch.dict(defterdar_app.SESSION_EXPIRES, {"eski": time.time() - 1, "yeni": time.time() + 60}, clear=True):
            self.assertIsNone(defterdar_app._session_user_id("eski"))
            self.assertEqual(defterdar_app._session_user_id("yeni"), "user_1")
            self.assertNotIn("eski", defterdar_app.ACTIVE_SESSIONS)

    # --- Okunan veriler ---

    def test_goals_are_returned_to_owner_only(self):
        self.client.post("/api/goals", json={"title": "Acil Fon", "target_amount": 1000})
        ledger = storage.load_ledger()
        self.assertEqual([g["title"] for g in accounting.compute_summary(ledger)[0]["goals"]], ["Acil Fon"])
        self.assertEqual(accounting.compute_summary(ledger, viewer_user_id="user_2")[0]["goals"], [])

    def test_custom_entry_response_never_contains_pin_hash(self):
        res = self.client.post("/api/custom-entries", json={"tab_name": "a", "date": self.today, "title": "g", "amount": 1})
        self.assertEqual(res.status_code, 200)
        self.assertNotIn("pin_hash", res.text)
        res = self.client.delete(f"/api/custom-entries/{res.json()['item']['id']}")
        self.assertNotIn("pin_hash", res.text)

    def test_owner_pin_change_logs_out_other_devices_only(self):
        self.assertEqual(self.client.put("/api/auth/settings", json={"user_1_new_pin": "123"}).status_code, 422)
        with patch.dict(defterdar_app.ACTIVE_SESSIONS, {"bu": "user_1", "eski": "user_1", "ortak": "user_2"}, clear=True):
            res = self.client.put("/api/auth/settings", json={"user_1_new_pin": "4321"},
                                  headers={"Cookie": f"{defterdar_app.SESSION_COOKIE_NAME}=bu"})
            self.assertEqual(res.status_code, 200, res.text)
            self.assertEqual(set(defterdar_app.ACTIVE_SESSIONS), {"bu", "ortak"})

    def test_editing_records_with_null_amounts_works(self):
        ledger = storage.load_ledger()
        ledger["receipts"] = [{"id": "rec_1", "date": self.today, "total_amount": 0, "item_count": 1}]
        ledger["expenses"] = [{"id": "eski", "receipt_id": "rec_1", "date": self.today, "merchant": "Bakkal",
                               "item_name": "Eski", "category": "Market", "quantity": None,
                               "unit_price": None, "total_price": None}]
        storage.save_ledger(ledger)
        self._expense(price=40.0, receipt_id="rec_1")
        self.assertEqual(self._state()["ledger"]["receipts"][0]["total_amount"], 40.0)
        res = self.client.put("/api/expenses/eski", json={"quantity": 2})
        self.assertEqual(res.status_code, 200, res.text)

    def test_explicit_total_rounds_half_kurus_up(self):
        item = self._expense(price=1.0, total_price=1.005)
        self.assertEqual(item["total_price"], 1.01)

    def test_reply_keeps_cors_headers_with_request_id(self):
        headers = {"X-Request-Id": "baslik-dene", "Origin": "http://localhost:8765"}
        body = {"date": self.today, "title": "Maaş", "amount": 10, "category": "Maaş"}
        for _ in range(2):  # ilk yanıt ve yinelenen yanıt
            res = self.client.post("/api/incomes", json=body, headers=headers)
            self.assertEqual(res.status_code, 200, res.text)
            self.assertEqual(res.headers.get("access-control-allow-origin"), "http://localhost:8765")

    def test_github_backup_refuses_to_report_success_from_another_branch(self):
        calls = []

        def fake_git(args, timeout=30):
            calls.append(args[0])
            return type("P", (), {"stdout": "deneme\n", "stderr": "", "returncode": 0})()

        with patch.object(defterdar_app, "_run_git", side_effect=fake_git):
            res = self.client.post("/api/github-sync")
        self.assertEqual(res.status_code, 409, res.text)
        self.assertNotIn("commit", calls)

    def test_github_backup_never_sends_the_ledger_to_a_public_repo(self):
        calls = []

        def fake_git(args, timeout=30):
            calls.append(args[0])
            return type("P", (), {"stdout": "main\n", "stderr": "", "returncode": 0})()

        def http_error(code):
            return urllib.error.HTTPError("https://api.github.com", code, "x", None, None)

        with patch.object(defterdar_app, "_run_git", side_effect=fake_git), \
             patch.object(defterdar_app, "_detect_github_repo", return_value="a/b"):
            with patch.object(defterdar_app, "_fetch_github_json", return_value={}):
                public = self.client.post("/api/github-sync")
            with patch.object(defterdar_app, "_fetch_github_json", side_effect=http_error(403)):
                unknown = self.client.post("/api/github-sync")
        self.assertEqual((public.status_code, unknown.status_code), (409, 500))
        self.assertEqual(set(calls), {"rev-parse"})


if __name__ == "__main__":
    unittest.main()
