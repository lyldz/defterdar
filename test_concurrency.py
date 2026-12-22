"""Eşzamanlılık (H1) regresyon testleri: tüm defter yazma yolları tek ortak kilitle korunmalı."""
import asyncio
import io
import shutil
import tempfile
import threading
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime
from pathlib import Path
from unittest.mock import patch

from fastapi import HTTPException, UploadFile
from fastapi.testclient import TestClient
from PIL import Image

import accounting
import app as defterdar_app
import storage


class LedgerConcurrencyTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_concurrency_test_"))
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
        # İlk defteri oluştur
        storage.load_ledger()

    def tearDown(self):
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _make_expense_payload(self, idx: int, **overrides):
        body = {
            "date": date.today().isoformat(),
            "merchant": f"Market {idx}",
            "item_name": f"Ürün {idx}",
            "category": "Market",
            "unit_price": 10.0 + idx,
            **overrides,
        }
        return defterdar_app.ExpenseItemCreate(**body)

    def test_20_concurrent_expense_adds_preserve_all_records(self):
        n = 20
        barrier = threading.Barrier(n)

        def worker(i: int):
            barrier.wait()
            res = defterdar_app.add_expense(self._make_expense_payload(i), user_id="user_1")
            self.assertEqual(res["status"], "ok")
            return res["item"]["id"]

        with ThreadPoolExecutor(max_workers=n) as ex:
            ids = list(ex.map(worker, range(n)))

        ledger = storage.load_ledger()
        saved_ids = {e["id"] for e in ledger["expenses"]}
        self.assertEqual(len(ledger["expenses"]), n)
        self.assertEqual(saved_ids, set(ids))

    def test_20_concurrent_http_post_expenses_preserve_all_records(self):
        """HTTP (FastAPI + Depends) katmanı üzerinden 20 eşzamanlı POST /api/expenses → 20 kayıt."""
        # TestClient oturumu için kilidi kapat
        defterdar_app.update_security_settings(
            defterdar_app.SecuritySettingsUpdate(lock_enabled=False),
            user_id="user_1",
        )
        n = 20
        barrier = threading.Barrier(n)
        today = date.today().isoformat()

        def worker(i: int):
            with TestClient(defterdar_app.app) as client:
                barrier.wait()
                resp = client.post(
                    "/api/expenses",
                    json={
                        "date": today,
                        "merchant": f"HTTP Market {i}",
                        "item_name": f"HTTP Ürün {i}",
                        "category": "Market",
                        "unit_price": 20.0 + i,
                    },
                )
                self.assertEqual(resp.status_code, 200)
                body = resp.json()
                self.assertEqual(body["status"], "ok")
                return body["item"]["id"]

        with ThreadPoolExecutor(max_workers=n) as ex:
            ids = list(ex.map(worker, range(n)))

        ledger = storage.load_ledger()
        saved_ids = {e["id"] for e in ledger["expenses"]}
        self.assertEqual(len(ledger["expenses"]), n)
        self.assertEqual(saved_ids, set(ids))

    def test_20_concurrent_income_adds_preserve_all_records(self):
        n = 20
        barrier = threading.Barrier(n)
        today = date.today().isoformat()

        def worker(i: int):
            barrier.wait()
            res = defterdar_app.add_income(
                defterdar_app.IncomeCreate(
                    date=today,
                    title=f"Gelir {i}",
                    category="Ek İş / Freelance",
                    amount=100.0 + i,
                ),
                user_id="user_1",
            )
            self.assertEqual(res["status"], "ok")
            return res["item"]["id"]

        with ThreadPoolExecutor(max_workers=n) as ex:
            ids = list(ex.map(worker, range(n)))

        ledger = storage.load_ledger()
        saved_ids = {inc["id"] for inc in ledger["incomes"]}
        self.assertEqual(len(ledger["incomes"]), n)
        self.assertEqual(saved_ids, set(ids))

    def test_20_concurrent_mixed_expense_and_bulk_receipt_adds_preserve_all_records(self):
        """POST /api/expenses ile POST /api/receipts/bulk eşzamanlı çalışınca hiç kayıt kaybolmamalı."""
        n_single = 10
        n_bulk = 10
        barrier = threading.Barrier(n_single + n_bulk)
        today = date.today().isoformat()

        def add_single(i: int):
            barrier.wait()
            res = defterdar_app.add_expense(self._make_expense_payload(i), user_id="user_1")
            return ("single", res["item"]["id"])

        def add_bulk(i: int):
            barrier.wait()
            payload = defterdar_app.BulkReceiptCreate(
                date=today,
                merchant=f"Fiş Market {i}",
                items=[
                    defterdar_app.BulkReceiptItemCreate(
                        item_name=f"Fiş Kalem {i}",
                        category="Market",
                        unit_price=25.0 + i,
                    )
                ],
            )
            res = defterdar_app.add_bulk_receipt(payload, user_id="user_1")
            return ("bulk", res["receipt"]["id"])

        with ThreadPoolExecutor(max_workers=n_single + n_bulk) as ex:
            futs = [ex.submit(add_single, i) for i in range(n_single)]
            futs += [ex.submit(add_bulk, i) for i in range(n_bulk)]
            results = [f.result() for f in futs]

        single_ids = {rid for kind, rid in results if kind == "single"}
        receipt_ids = {rid for kind, rid in results if kind == "bulk"}
        ledger = storage.load_ledger()
        saved_exp_ids = {e["id"] for e in ledger["expenses"]}
        saved_rcp_ids = {r["id"] for r in ledger["receipts"]}

        self.assertEqual(len(ledger["expenses"]), n_single + n_bulk)
        self.assertTrue(single_ids.issubset(saved_exp_ids))
        self.assertEqual(saved_rcp_ids, receipt_ids)

    def test_mixed_concurrent_add_update_delete_and_settings_preserve_all_changes(self):
        """Ekleme, güncelleme, silme ve ayar değişikliği eşzamanlı çalışınca hiçbir değişiklik kaybolmamalı."""
        to_update = [
            defterdar_app.add_expense(
                self._make_expense_payload(i, item_name=f"Güncellenecek {i}"),
                user_id="user_1",
            )["item"]["id"]
            for i in range(5)
        ]
        to_delete = [
            defterdar_app.add_expense(
                self._make_expense_payload(100 + i, item_name=f"Silinecek {i}"),
                user_id="user_1",
            )["item"]["id"]
            for i in range(5)
        ]

        total_workers = 10 + 5 + 5 + 2 + 3
        barrier = threading.Barrier(total_workers)

        def do_add(i: int):
            barrier.wait()
            return defterdar_app.add_expense(
                self._make_expense_payload(200 + i, item_name=f"Yeni {i}"),
                user_id="user_1",
            )["item"]["id"]

        def do_update(idx: int, item_id: str):
            barrier.wait()
            defterdar_app.update_expense(
                item_id,
                defterdar_app.ExpenseItemUpdate(notes=f"guncellendi-{idx}", unit_price=555.0 + idx),
                user_id="user_1",
            )
            return item_id

        def do_delete(item_id: str):
            barrier.wait()
            defterdar_app.delete_expense(item_id, user_id="user_1")
            return item_id

        def do_setting_aidat():
            barrier.wait()
            defterdar_app.update_security_settings(
                defterdar_app.SecuritySettingsUpdate(monthly_aidat_amount=975.0),
                user_id="user_1",
            )

        def do_setting_toast():
            barrier.wait()
            defterdar_app.update_security_settings(
                defterdar_app.SecuritySettingsUpdate(toast_duration_ms=4444),
                user_id="user_1",
            )

        def do_goal(i: int):
            barrier.wait()
            return defterdar_app.create_goal(
                defterdar_app.GoalCreate(title=f"Hedef {i}", target_amount=1000.0 + i),
                user_id="user_1",
            )["goal"]["id"]

        with ThreadPoolExecutor(max_workers=total_workers) as ex:
            add_futs = [ex.submit(do_add, i) for i in range(10)]
            upd_futs = [ex.submit(do_update, idx, eid) for idx, eid in enumerate(to_update)]
            del_futs = [ex.submit(do_delete, eid) for eid in to_delete]
            set_futs = [ex.submit(do_setting_aidat), ex.submit(do_setting_toast)]
            goal_futs = [ex.submit(do_goal, i) for i in range(3)]

            added_ids = {f.result() for f in add_futs}
            for f in upd_futs + del_futs + set_futs:
                f.result()
            goal_ids = {f.result() for f in goal_futs}

        ledger = storage.load_ledger()
        exp_by_id = {e["id"]: e for e in ledger["expenses"]}

        # 5 güncellenen + 10 yeni = 15 harcama; 5 silinen tamamen gitmiş olmalı
        self.assertEqual(len(exp_by_id), 15)
        self.assertTrue(added_ids.issubset(exp_by_id.keys()))
        for eid in to_delete:
            self.assertNotIn(eid, exp_by_id)
        for idx, eid in enumerate(to_update):
            self.assertIn(eid, exp_by_id)
            self.assertEqual(exp_by_id[eid]["notes"], f"guncellendi-{idx}")
            self.assertEqual(exp_by_id[eid]["total_price"], 555.0 + idx)

        # İki ayrı ayar güncellemesi de korunmuş olmalı
        self.assertEqual(ledger["settings"]["monthly_aidat_amount"], 975.0)
        self.assertEqual(ledger["settings"]["toast_duration_ms"], 4444)

        # 3 hedef de korunmuş olmalı
        self.assertEqual({g["id"] for g in ledger.get("goals", [])}, goal_ids)

    def test_concurrent_payments_on_card_and_hand_debt_preserve_all_payments(self):
        today = date.today().isoformat()
        card_id = defterdar_app.add_credit_card(
            defterdar_app.CreditCardCreate(
                card_name="Test Kart",
                bank_name="Banka",
                statement_debt=1000.0,
            ),
            user_id="user_1",
        )["item"]["id"]
        debt_id = defterdar_app.add_hand_debt(
            defterdar_app.HandDebtCreate(
                creditor="Arkadaş",
                asset_type="TRY",
                asset_label="TL",
                borrowed_amount=1000.0,
                borrow_date=today,
            ),
            user_id="user_1",
        )["item"]["id"]

        n = 10
        barrier = threading.Barrier(n * 2)

        def pay_card(_):
            barrier.wait()
            defterdar_app.pay_credit_card(card_id, defterdar_app.DebtPaymentInput(amount=50.0), user_id="user_1")

        def pay_debt(_):
            barrier.wait()
            defterdar_app.pay_hand_debt(debt_id, defterdar_app.DebtPaymentInput(amount=25.0), user_id="user_1")

        with ThreadPoolExecutor(max_workers=n * 2) as ex:
            futs = [ex.submit(pay_card, i) for i in range(n)] + [ex.submit(pay_debt, i) for i in range(n)]
            for f in futs:
                f.result()

        ledger = storage.load_ledger()
        card = next(c for c in ledger["credit_cards"] if c["id"] == card_id)
        debt = next(d for d in ledger["hand_debts"] if d["id"] == debt_id)
        self.assertEqual(card["paid_amount"], 500.0)
        self.assertEqual(card["remaining_debt"], 500.0)
        self.assertEqual(len(card["payments"]), n)
        self.assertEqual(debt["paid_amount"], 250.0)
        self.assertEqual(debt["remaining_amount"], 750.0)
        self.assertEqual(len(debt["payments"]), n)

    def test_apply_recurring_nested_call_has_no_deadlock_and_prevents_double_apply(self):
        rec = defterdar_app.add_recurring(
            defterdar_app.RecurringCreate(
                kind="expense",
                title="İnternet",
                amount=300.0,
                category="Fatura",
                merchant="ISS",
            ),
            user_id="user_1",
        )["item"]

        n = 5
        barrier = threading.Barrier(n)
        outcomes = []

        def worker(_):
            barrier.wait()
            try:
                defterdar_app.apply_recurring(rec["id"], defterdar_app.RecurringApply(), user_id="user_1")
                return "ok"
            except HTTPException as exc:
                return exc.status_code

        with ThreadPoolExecutor(max_workers=n) as ex:
            futs = [ex.submit(worker, i) for i in range(n)]
            outcomes = [f.result(timeout=5) for f in futs]

        self.assertEqual(outcomes.count("ok"), 1)
        self.assertEqual(outcomes.count(409), n - 1)
        ledger = storage.load_ledger()
        self.assertEqual(len(ledger["expenses"]), 1)
        saved_rec = next(r for r in ledger["recurring"] if r["id"] == rec["id"])
        self.assertEqual(len(saved_rec["applied_cycles"]), 1)

    def test_apply_recurring_saves_record_and_cycle_marker_together(self):
        today = date.today().isoformat()
        cycle = defterdar_app._cycle_start_of(storage.load_ledger(), today)
        original_save = defterdar_app.save_ledger

        for kind, collection, title, title_field in (
            ("expense", "expenses", "İnternet", "item_name"),
            ("income", "incomes", "Maaş", "title"),
            ("deduction", "bank_deductions", "Banka masrafı", "title"),
        ):
            with self.subTest(kind=kind):
                rec = defterdar_app.add_recurring(
                    defterdar_app.RecurringCreate(kind=kind, title=title, amount=300.0),
                    user_id="user_1",
                )["item"]
                save_calls = 0

                def save_once_then_fail(ledger):
                    nonlocal save_calls
                    save_calls += 1
                    if save_calls > 1:
                        raise OSError("simulated second-save failure")
                    original_save(ledger)

                with patch.object(defterdar_app, "save_ledger", side_effect=save_once_then_fail):
                    result = defterdar_app.apply_recurring(
                        rec["id"], defterdar_app.RecurringApply(date=today), user_id="user_1"
                    )

                self.assertEqual(result["status"], "ok")
                self.assertEqual(save_calls, 1)
                ledger = storage.load_ledger()
                self.assertEqual(
                    len([entry for entry in ledger[collection] if entry[title_field] == title]),
                    1,
                )
                saved_rec = next(r for r in ledger["recurring"] if r["id"] == rec["id"])
                self.assertEqual(saved_rec["applied_cycles"], [cycle])
                with self.assertRaises(HTTPException) as exc:
                    defterdar_app.apply_recurring(
                        rec["id"], defterdar_app.RecurringApply(date=today), user_id="user_1"
                    )
                self.assertEqual(exc.exception.status_code, 409)

    def test_concurrent_closing_snapshot_written_only_once(self):
        """accounting.compute_summary içindeki kapanış anlık görüntüsü TOCTOU olmadan tek kez yazılmalı."""
        now = datetime.now()
        cur_start, _, _ = accounting.get_15_to_14_cycle(now, cycle_start_day=15)
        prev_start, prev_end, _ = accounting.get_previous_cycle(cur_start, cycle_start_day=15)

        defterdar_app.add_expense(
            self._make_expense_payload(1, date=prev_start, unit_price=250.0),
            user_id="user_1",
        )
        # Varsa önceki kapanış dosyasını temizle ki eşzamanlı ilk yazımı test edelim
        closing_file = self.closings_dir / f"closing_{prev_end}.json"
        closing_file.unlink(missing_ok=True)

        orig_atomic = storage._atomic_write_json
        closing_write_count = 0
        count_lock = threading.Lock()

        def spy_atomic(target_path: Path, payload):
            nonlocal closing_write_count
            if target_path.parent == self.closings_dir:
                time.sleep(0.02)
                with count_lock:
                    closing_write_count += 1
            return orig_atomic(target_path, payload)

        n = 8
        barrier = threading.Barrier(n)

        def reader(_):
            barrier.wait()
            return defterdar_app.get_ledger(user_id="user_1")

        with patch.object(storage, "_atomic_write_json", side_effect=spy_atomic):
            with ThreadPoolExecutor(max_workers=n) as ex:
                results = list(ex.map(reader, range(n)))

        self.assertEqual(closing_write_count, 1)
        self.assertTrue(closing_file.exists())
        for res in results:
            self.assertEqual(len(res["summary"]["closings_archive"]), 1)

    def test_async_parse_pdf_does_not_block_event_loop_and_does_not_hold_lock_during_ocr(self):
        """async def /api/parse-pdf kilit beklerken olay döngüsünü bloklamamalı ve OCR kilitsiz çalışmalı."""
        ocr_started = threading.Event()
        allow_ocr_finish = threading.Event()
        expense_added_during_ocr = threading.Event()

        def fake_ocr(content, **kwargs):
            ocr_started.set()
            # OCR sürerken başka bir iş parçacığı defter kilidini alıp harcama ekleyebilmeli
            allow_ocr_finish.wait(timeout=3.0)
            return "TARİH: 02.12.2026\nSÜT 1L %01 *32,50\nTOPLAM *32,50\n"

        async def scenario():
            # 1) Dış thread kilidi tutarken parse_uploaded_pdf çağrıldığında event loop bloklanmamalı
            lock_acquired = threading.Event()
            release_lock = threading.Event()

            def lock_holder():
                with storage._FILE_LOCK:
                    lock_acquired.set()
                    release_lock.wait(timeout=2.0)

            holder = threading.Thread(target=lock_holder)
            holder.start()
            lock_acquired.wait(timeout=2.0)

            image_buffer = io.BytesIO()
            Image.new("RGB", (2, 2)).save(image_buffer, format="JPEG")
            upload = UploadFile(filename="fis.jpg", file=io.BytesIO(image_buffer.getvalue()))
            ticks = 0

            async def ticker():
                nonlocal ticks
                for _ in range(5):
                    await asyncio.sleep(0.01)
                    ticks += 1
                release_lock.set()

            with patch.object(defterdar_app, "extract_text_from_image", side_effect=fake_ocr):
                parse_task = asyncio.create_task(
                    defterdar_app.parse_uploaded_pdf(
                        file=upload, raw_text=None, default_date=None, user_id="user_1"
                    )
                )
                tick_task = asyncio.create_task(ticker())

                # Ticker tamamlanabilmeli (event loop kilit yüzünden donmadıysa)
                await asyncio.wait_for(tick_task, timeout=1.5)
                self.assertEqual(ticks, 5)

                # OCR başlamasını bekle ve OCR sürerken harcama ekleyebildiğimizi doğrula
                await asyncio.to_thread(ocr_started.wait, 2.0)
                self.assertTrue(ocr_started.is_set())

                def concurrent_writer():
                    defterdar_app.add_expense(self._make_expense_payload(99), user_id="user_1")
                    expense_added_during_ocr.set()

                writer = threading.Thread(target=concurrent_writer)
                writer.start()
                await asyncio.to_thread(writer.join, 2.0)
                self.assertTrue(
                    expense_added_during_ocr.is_set(),
                    "OCR çalışırken defter kilidi tutulmamalı.",
                )

                allow_ocr_finish.set()
                parsed = await asyncio.wait_for(parse_task, timeout=2.0)
                holder.join(timeout=2.0)
                return parsed

        parsed = asyncio.run(scenario())
        self.assertEqual(parsed["item_count"], 1)
        self.assertEqual(len(storage.load_ledger()["expenses"]), 1)

    def test_sync_to_github_locks_working_tree_ops_but_not_network_ops(self):
        """sync_to_github add/commit ve rebase sırasında kilidi tutmalı; fetch/push sırasında tutmamalı."""
        observed: dict[str, bool] = {}

        def is_lock_held_by_other_thread() -> bool:
            acquired = [False]

            def probe():
                got = storage._FILE_LOCK.acquire(blocking=False)
                if got:
                    acquired[0] = True
                    storage._FILE_LOCK.release()

            t = threading.Thread(target=probe)
            t.start()
            t.join(timeout=2.0)
            return not acquired[0]

        class _FakeProc:
            def __init__(self, stdout=""):
                self.stdout = stdout
                self.stderr = ""
                self.returncode = 0

        def fake_run_git(args, timeout=30):
            cmd = args[0]
            observed[cmd] = is_lock_held_by_other_thread()
            if cmd == "rev-parse":
                return _FakeProc("main\n")
            if cmd == "diff":
                return _FakeProc("data/defterdar.json\n")
            if cmd == "rev-list":
                return _FakeProc("1\n")
            return _FakeProc("")

        with patch.object(defterdar_app, "_run_git", side_effect=fake_run_git), \
             patch.object(defterdar_app, "_github_repo_is_public", return_value=False):
            res = defterdar_app.sync_to_github(user_id="user_1")

        self.assertEqual(res["status"], "ok")
        self.assertTrue(observed.get("add"), "git add sırasında defter kilidi tutulmalı")
        self.assertTrue(observed.get("commit"), "git commit sırasında defter kilidi tutulmalı")
        self.assertTrue(observed.get("rebase"), "git rebase --autostash sırasında defter kilidi tutulmalı")
        self.assertFalse(observed.get("fetch"), "git fetch (ağ) sırasında defter kilidi tutulmamalı")
        self.assertFalse(observed.get("push"), "git push (ağ) sırasında defter kilidi tutulmamalı")


if __name__ == "__main__":
    unittest.main()
