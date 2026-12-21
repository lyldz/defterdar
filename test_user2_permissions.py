"""H2 — 2. Kullanıcı (Ortak Ev Hesabı) yetki ve veri izolasyonu testleri."""

import asyncio
import io
import json
import shutil
import tempfile
import unittest
from datetime import date
from pathlib import Path
from unittest.mock import patch

from fastapi import HTTPException, Response, UploadFile

import accounting
import app as defterdar_app
import storage
from PIL import Image


class User2PermissionsTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_h2_test_"))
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
        storage.load_ledger()

    def tearDown(self):
        defterdar_app.ACTIVE_SESSIONS.clear()
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _seed_full_ledger(self):
        """1. ve 2. kullanıcı için uydurma örnek veriler oluşturur."""
        defterdar_app.update_security_settings(
            defterdar_app.SecuritySettingsUpdate(
                opening_balance=25000.0,
                user_2_enabled=True,
                user_2_new_pin="2468",
            ),
            user_id="user_1",
        )
        inc = defterdar_app.add_income(
            defterdar_app.IncomeCreate(date=self.today, title="Örnek Maaş", amount=50000.0),
            user_id="user_1",
        )["item"]
        ded = defterdar_app.add_bank_deduction(
            defterdar_app.BankDeductionCreate(date=self.today, title="Örnek Kesinti", amount=1200.0),
            user_id="user_1",
        )["item"]
        cc = defterdar_app.add_credit_card(
            defterdar_app.CreditCardCreate(
                card_name="Örnek Kart", bank_name="Örnek Banka", statement_debt=8000.0
            ),
            user_id="user_1",
        )["item"]
        hd = defterdar_app.add_hand_debt(
            defterdar_app.HandDebtCreate(
                creditor="Örnek Kişi", asset_type="gram_24", borrowed_amount=2.0, borrow_date=self.today
            ),
            user_id="user_1",
        )["item"]
        goal = defterdar_app.create_goal(
            defterdar_app.GoalCreate(title="Örnek Hedef", target_amount=10000.0, current_amount=3000.0),
            user_id="user_1",
        )["goal"]
        defterdar_app.update_budgets(
            defterdar_app.BudgetsUpdate(budgets={"grp_food": 5000.0, "grp_tech": 1500.0}),
            user_id="user_1",
        )
        rec = defterdar_app.add_recurring(
            defterdar_app.RecurringCreate(
                kind="expense", title="Örnek Abonelik", amount=250.0, expense_scope="sahsi"
            ),
            user_id="user_1",
        )["item"]
        aidat = defterdar_app.add_aidat_month(
            defterdar_app.AidatCreate(month_key=self.today[:7], amount=500.0, status="unpaid"),
            user_id="user_1",
        )["item"]
        stl = {"id": "stl_seed0001", "cycle_start": self.today, "amount": 100.0,
               "from_user": "user_2", "to_user": "user_1", "date": self.today, "notes": ""}
        seeded = storage.load_ledger()
        seeded.setdefault("settlements", []).insert(0, stl)
        storage.save_ledger(seeded)
        cst = defterdar_app.add_custom_entry(
            defterdar_app.CustomEntryCreate(
                tab_name="Özel", date=self.today, title="Örnek Özel Not", amount=777.0
            ),
            user_id="user_1",
        )["item"]

        # Fiş görselleri
        (self.uploads_dir / "u1_mixed.jpg").write_bytes(b"MIXED_IMG")
        (self.uploads_dir / "u1_private.jpg").write_bytes(b"PRIVATE_IMG")
        (self.uploads_dir / "u1_orphan.pdf").write_bytes(b"ORPHAN_PDF")

        # Karma fiş: 1 ortak + 1 şahsi kalem
        mixed_rcp = defterdar_app.add_bulk_receipt(
            defterdar_app.BulkReceiptCreate(
                date=self.today,
                merchant="Örnek Market",
                image_filename="u1_mixed.jpg",
                items=[
                    defterdar_app.BulkReceiptItemCreate(
                        item_name="Ortak Süt", category="Market", unit_price=120.0, expense_scope="ortak"
                    ),
                    defterdar_app.BulkReceiptItemCreate(
                        item_name="Şahsi Kahve", category="Market", unit_price=380.0, expense_scope="sahsi"
                    ),
                ],
            ),
            user_id="user_1",
        )["receipt"]

        # Yalnız şahsi fiş
        private_rcp = defterdar_app.add_bulk_receipt(
            defterdar_app.BulkReceiptCreate(
                date=self.today,
                merchant="Örnek Kafe",
                image_filename="u1_private.jpg",
                items=[
                    defterdar_app.BulkReceiptItemCreate(
                        item_name="Şahsi Tatlı", category="Yeme & İçme", unit_price=210.0, expense_scope="sahsi"
                    ),
                ],
            ),
            user_id="user_1",
        )["receipt"]

        # 1. kullanıcı ortak harcaması (kart bağlı + client_request_id)
        u1_ortak = defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(
                date=self.today,
                merchant="Örnek Manav",
                item_name="Domates",
                category="Market",
                unit_price=80.0,
                expense_scope="ortak",
                card_id=cc["id"],
                client_request_id="req-u1-ortak",
            ),
            user_id="user_1",
        )["item"]

        # 1. kullanıcı Vodafone (hep şahsi)
        u1_vodafone = defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(
                date=self.today,
                merchant="Vodafone",
                item_name="Vodafone Cep Faturası",
                category="Vodafone Cep Faturası",
                unit_price=450.0,
                expense_scope="sahsi",
                client_request_id="req-u1-private",
            ),
            user_id="user_1",
        )["item"]

        # 1. kullanıcı Taş Ocağı (eski dönem — available_cycles sızıntı testi)
        u1_tas = defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(
                date="2024-03-20",
                merchant="Örnek Lokanta",
                item_name="Taş Ocağı Yemek",
                category="Taş Ocağı Yemek Parası",
                unit_price=900.0,
                expense_scope="sahsi",
                is_tas_ocagi=True,
            ),
            user_id="user_1",
        )["item"]

        # 2. kullanıcı ortak harcaması
        u2_ortak = defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(
                date=self.today,
                merchant="Örnek Fırın",
                item_name="Ekmek",
                category="Fırın & Unlu Mamul",
                unit_price=40.0,
                expense_scope="ortak",
            ),
            user_id="user_2",
        )["item"]

        # Disk üzerinde eski dönem kapanış arşivi (1. kullanıcının şahsi verileriyle)
        storage.save_closing_snapshot(
            "2025-11-14",
            {
                "cycle_start": "2025-10-15",
                "cycle_end": "2025-11-14",
                "cycle_ortak_total": 1000.0,
                "cycle_sahsi_total": 4500.0,
                "cycle_income": 50000.0,
                "tas_ocagi_cycle_total": 900.0,
            },
        )

        return {
            "inc": inc,
            "ded": ded,
            "cc": cc,
            "hd": hd,
            "goal": goal,
            "rec": rec,
            "aidat": aidat,
            "stl": stl,
            "cst": cst,
            "mixed_rcp": mixed_rcp,
            "private_rcp": private_rcp,
            "u1_ortak": u1_ortak,
            "u1_vodafone": u1_vodafone,
            "u1_tas": u1_tas,
            "u2_ortak": u2_ortak,
        }

    def test_user2_ledger_hides_all_user1_private_data(self):
        seeded = self._seed_full_ledger()

        res2 = defterdar_app.get_ledger(user_id="user_2")
        l2, s2 = res2["ledger"], res2["summary"]

        # Yalnız ortak harcamalar görünür
        exp_names = {e["item_name"] for e in l2["expenses"]}
        self.assertEqual(exp_names, {"Ortak Süt", "Domates", "Ekmek"})
        for e in l2["expenses"]:
            self.assertEqual(e["expense_scope"], "ortak")
            self.assertFalse(e.get("is_tas_ocagi", False))
            self.assertEqual(e.get("card_id", ""), "")

        # Şahsi listeler tamamen boş
        self.assertEqual(l2["incomes"], [])
        self.assertEqual(l2["bank_deductions"], [])
        self.assertEqual(l2["credit_cards"], [])
        self.assertEqual(l2["hand_debts"], [])
        self.assertEqual(l2["custom_entries"], [])
        self.assertEqual(l2["recurring"], [])

        # Bakiye, gelir, kesinti, borç, Vodafone, Taş Ocağı ve bütçe gizli
        self.assertEqual(l2["settings"]["opening_balance"], 0.0)
        self.assertEqual(s2["wallet"]["opening_balance"], 0.0)
        self.assertEqual(s2["wallet"]["total_inflow"], 0.0)
        self.assertEqual(s2["wallet"]["total_cash_outflow"], 0.0)
        self.assertEqual(s2["wallet"]["wallet_balance"], 0.0)
        self.assertEqual(s2["wallet"]["credit_card_accumulated_all"], 0.0)
        self.assertEqual(s2["wallet"]["credit_card_cycle_spend"], 0.0)
        self.assertEqual(s2["net_cash_flow"], 0.0)
        self.assertEqual(s2["total_income"], 0.0)
        self.assertEqual(s2["monthly_income"], 0.0)
        self.assertEqual(s2["total_deductions"], 0.0)
        self.assertEqual(s2["monthly_deductions"], 0.0)
        self.assertEqual(s2["total_cc_debt"], 0.0)
        self.assertEqual(s2["hand_debt_total_tl"], 0.0)
        self.assertEqual(s2["gold_debt_total_tl"], 0.0)
        self.assertEqual(s2["gold_breakdown"], {})
        self.assertEqual(s2["cycle_sahsi_total"], 0.0)
        self.assertEqual(s2["vodafone_all_total"], 0.0)
        self.assertEqual(s2["tas_ocagi_all_total"], 0.0)
        self.assertEqual(s2["tas_ocagi_records"], [])
        for grp in s2["by_group"].values():
            self.assertEqual(grp["budget"], 0.0)

        # Kapanış arşivi ve önceki kapanış şahsi veri sızdırmaz
        self.assertEqual(s2["closings_archive"], [])
        self.assertEqual(s2["previous_closing"]["cycle_sahsi_total"], 0.0)
        self.assertEqual(s2["previous_closing"]["cycle_income"], 0.0)
        self.assertEqual(s2["previous_closing"]["cycle_deductions"], 0.0)
        self.assertEqual(s2["previous_closing"]["tas_ocagi_cycle_total"], 0.0)

        # Fişler: şahsi fiş gizli, karma fiş yalnız ortak kalem toplamını gösterir
        rcp_ids = [r["id"] for r in l2["receipts"]]
        self.assertEqual(rcp_ids, [seeded["mixed_rcp"]["id"]])
        self.assertEqual(l2["receipts"][0]["item_count"], 1)
        self.assertEqual(l2["receipts"][0]["total_amount"], 120.0)

        # Eski dönemdeki yalnız-şahsi Taş Ocağı kaydı available_cycles listesine sızmaz
        cycle_starts = {c["start"] for c in s2["available_cycles"]}
        self.assertNotIn("2024-03-15", cycle_starts)

        # Ortak aidat ve mahsuplaşma görünmeye devam eder
        self.assertEqual(len(l2["aidat_ledger"]), 1)
        self.assertEqual(len(l2["settlements"]), 1)

        # 1. kullanıcı kendi tüm verilerini görmeye devam eder
        res1 = defterdar_app.get_ledger(user_id="user_1")
        l1, s1 = res1["ledger"], res1["summary"]
        self.assertEqual(len(l1["incomes"]), 1)
        self.assertEqual(len(l1["credit_cards"]), 1)
        self.assertEqual(len(l1["hand_debts"]), 1)
        self.assertEqual(s1["wallet"]["opening_balance"], 25000.0)
        self.assertGreater(s1["vodafone_all_total"], 0.0)
        self.assertGreater(s1["tas_ocagi_all_total"], 0.0)
        # Elle yazılan arşiv ile sunucunun kendiliğinden kapattığı geçmiş dönem (2024-03 harcaması)
        self.assertEqual(
            sorted(c["cycle_end"] for c in s1["closings_archive"]),
            ["2024-04-14", "2025-11-14"],
        )

    def test_user2_uploads_isolation_and_own_parse_pdf(self):
        self._seed_full_ledger()

        # 2. kullanıcı ortak harcamaya bağlı fiş görselini okuyabilir
        resp = defterdar_app.get_receipt_image("u1_mixed.jpg", user_id="user_2")
        self.assertEqual(Path(resp.path).name, "u1_mixed.jpg")

        # 1. kullanıcının şahsi, sahipsiz veya var olmayan dosyalarına 403
        for fname in ("u1_private.jpg", "u1_orphan.pdf", "nonexistent.jpg"):
            with self.assertRaises(HTTPException) as ctx:
                defterdar_app.get_receipt_image(fname, user_id="user_2")
            self.assertEqual(ctx.exception.status_code, 403)

        # 2. kullanıcı parse-pdf ile kendi dosyasını yükleyebilir (u2_ öneki alır) ve okuyabilir
        image_buffer = io.BytesIO()
        Image.new("RGB", (2, 2)).save(image_buffer, format="JPEG")
        upload = UploadFile(filename="fis.jpg", file=io.BytesIO(image_buffer.getvalue()))
        with patch.object(defterdar_app, "extract_text_from_image", return_value=""):
            parsed = asyncio.run(
                defterdar_app.parse_uploaded_pdf(
                    file=upload,
                    raw_text="BIM MARKET\nSUT 45,00",
                    default_date=None,
                    user_id="user_2",
                )
            )
        self.assertEqual(parsed["filename"], "fis.jpg")
        saved_u2 = [p.name for p in self.uploads_dir.glob("u2_*_fis.jpg")]
        self.assertEqual(len(saved_u2), 1)
        resp2 = defterdar_app.get_receipt_image(saved_u2[0], user_id="user_2")
        self.assertEqual(Path(resp2.path).name, saved_u2[0])

        # 2. kullanıcı 1. kullanıcının görselini kendi ortak harcamasına bağlayamaz
        with self.assertRaises(HTTPException) as ctx:
            defterdar_app.add_expense(
                defterdar_app.ExpenseItemCreate(
                    date=self.today,
                    merchant="Market",
                    item_name="Su",
                    category="Market",
                    unit_price=10.0,
                    expense_scope="ortak",
                    image_filename="u1_private.jpg",
                ),
                user_id="user_2",
            )
        self.assertEqual(ctx.exception.status_code, 403)

    def test_user2_expense_and_bulk_receipt_restrictions(self):
        seeded = self._seed_full_ledger()

        # Geçerli ortak harcama ekleme başarılı ve paid_by = user_2
        ok = defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(
                date=self.today,
                merchant="Örnek Market",
                item_name="Peynir",
                category="Market",
                unit_price=150.0,
                expense_scope="ortak",
            ),
            user_id="user_2",
        )
        self.assertEqual(ok["item"]["paid_by"], "user_2")
        self.assertEqual(ok["item"]["expense_scope"], "ortak")

        # Geçerli ortak toplu fiş ekleme başarılı
        ok_bulk = defterdar_app.add_bulk_receipt(
            defterdar_app.BulkReceiptCreate(
                date=self.today,
                merchant="Örnek Market",
                items=[
                    defterdar_app.BulkReceiptItemCreate(
                        item_name="Yoğurt", category="Market", unit_price=60.0, expense_scope="ortak"
                    )
                ],
            ),
            user_id="user_2",
        )
        self.assertEqual(ok_bulk["receipt"]["paid_by"], "user_2")
        self.assertEqual(ok_bulk["items_added"], 1)

        # Yasaklı ekleme senaryoları -> 403
        forbidden_payloads = [
            # Şahsi harcama
            dict(date=self.today, merchant="Kafe", item_name="Kahve", category="Yeme & İçme", unit_price=50.0, expense_scope="sahsi"),
            # Başka kullanıcı adına ekleme
            dict(date=self.today, merchant="Market", item_name="Süt", category="Market", unit_price=30.0, expense_scope="ortak", paid_by="user_1"),
            # Taş Ocağı bayrağı
            dict(date=self.today, merchant="Lokanta", item_name="Yemek", category="Yeme & İçme", unit_price=100.0, expense_scope="ortak", is_tas_ocagi=True),
            # Taş Ocağı kategori/metin
            dict(date=self.today, merchant="Lokanta", item_name="Taş Ocağı Yemek", category="Taş Ocağı Yemek Parası", unit_price=100.0, expense_scope="ortak"),
            # Vodafone faturası
            dict(date=self.today, merchant="Vodafone", item_name="Vodafone Fatura", category="Vodafone Cep Faturası", unit_price=300.0, expense_scope="ortak"),
            # 1. kullanıcının kartına bağlama
            dict(date=self.today, merchant="Market", item_name="Ekmek", category="Market", unit_price=20.0, expense_scope="ortak", card_id=seeded["cc"]["id"]),
            # 1. kullanıcının fişine bağlama
            dict(date=self.today, merchant="Market", item_name="Ekmek", category="Market", unit_price=20.0, expense_scope="ortak", receipt_id=seeded["mixed_rcp"]["id"]),
            # 1. kullanıcının client_request_id değerini çalma
            dict(date=self.today, merchant="Market", item_name="Ekmek", category="Market", unit_price=20.0, expense_scope="ortak", client_request_id="req-u1-private"),
        ]
        for body in forbidden_payloads:
            with self.subTest(body=body):
                with self.assertRaises(HTTPException) as ctx:
                    defterdar_app.add_expense(defterdar_app.ExpenseItemCreate(**body), user_id="user_2")
                self.assertEqual(ctx.exception.status_code, 403)

        # Özel kurallar kapalı olsa bile Vodafone/Taş Ocağı 2. kullanıcıya yasak
        defterdar_app.update_security_settings(
            defterdar_app.SecuritySettingsUpdate(enforce_special_rules=False),
            user_id="user_1",
        )
        with self.assertRaises(HTTPException) as ctx:
            defterdar_app.add_expense(
                defterdar_app.ExpenseItemCreate(
                    date=self.today,
                    merchant="Vodafone",
                    item_name="Cep Faturası",
                    category="Fatura",
                    unit_price=300.0,
                    expense_scope="ortak",
                ),
                user_id="user_2",
            )
        self.assertEqual(ctx.exception.status_code, 403)

        # Toplu fişte şahsi / Vodafone / başka kullanıcı / başkasına ait görsel -> 403
        for bulk_body in (
            defterdar_app.BulkReceiptCreate(
                date=self.today,
                merchant="Market",
                paid_by="user_1",
                items=[defterdar_app.BulkReceiptItemCreate(item_name="Su", unit_price=10.0, expense_scope="ortak")],
            ),
            defterdar_app.BulkReceiptCreate(
                date=self.today,
                merchant="Market",
                image_filename="u1_private.jpg",
                items=[defterdar_app.BulkReceiptItemCreate(item_name="Su", unit_price=10.0, expense_scope="ortak")],
            ),
            defterdar_app.BulkReceiptCreate(
                date=self.today,
                merchant="Market",
                items=[defterdar_app.BulkReceiptItemCreate(item_name="Kahve", unit_price=50.0, expense_scope="sahsi")],
            ),
            defterdar_app.BulkReceiptCreate(
                date=self.today,
                merchant="Vodafone",
                items=[defterdar_app.BulkReceiptItemCreate(item_name="Vodafone Fatura", category="Fatura", unit_price=300.0, expense_scope="ortak")],
            ),
        ):
            with self.assertRaises(HTTPException) as ctx:
                defterdar_app.add_bulk_receipt(bulk_body, user_id="user_2")
            self.assertEqual(ctx.exception.status_code, 403)

    def test_user2_cannot_modify_or_delete_any_records_or_call_owner_endpoints(self):
        seeded = self._seed_full_ledger()
        before_snapshot = json.dumps(storage.load_ledger(), sort_keys=True)

        calls = [
            # Ayarlar & kullanıcı/PIN yönetimi
            ("GET /api/settings", lambda: defterdar_app.get_settings(user_id="user_2")),
            ("PUT /api/auth/settings", lambda: defterdar_app.update_security_settings(defterdar_app.SecuritySettingsUpdate(app_name="X"), user_id="user_2")),
            ("POST /api/settings/reset", lambda: defterdar_app.reset_settings_endpoint(user_id="user_2")),
            ("GET /api/settings/export", lambda: defterdar_app.export_settings_endpoint(user_id="user_2")),
            ("POST /api/settings/import", lambda: defterdar_app.import_settings_endpoint(defterdar_app.SettingsImportInput(raw_json="{}"), user_id="user_2")),
            # Harcama düzenleme, kapsam değiştirme ve silme (1. ve 2. kullanıcı kayıtları dahil)
            ("PUT /api/expenses (u1 ortak)", lambda: defterdar_app.update_expense(seeded["u1_ortak"]["id"], defterdar_app.ExpenseItemUpdate(unit_price=1.0), user_id="user_2")),
            ("PUT /api/expenses (u1 vodafone)", lambda: defterdar_app.update_expense(seeded["u1_vodafone"]["id"], defterdar_app.ExpenseItemUpdate(expense_scope="ortak"), user_id="user_2")),
            ("PUT /api/expenses (u2 ortak)", lambda: defterdar_app.update_expense(seeded["u2_ortak"]["id"], defterdar_app.ExpenseItemUpdate(unit_price=1.0), user_id="user_2")),
            ("POST /api/expenses/toggle-scope (u1)", lambda: defterdar_app.toggle_expense_scope(seeded["u1_ortak"]["id"], user_id="user_2")),
            ("POST /api/expenses/toggle-scope (u2)", lambda: defterdar_app.toggle_expense_scope(seeded["u2_ortak"]["id"], user_id="user_2")),
            ("DELETE /api/expenses (u1 ortak)", lambda: defterdar_app.delete_expense(seeded["u1_ortak"]["id"], user_id="user_2")),
            ("DELETE /api/expenses (u1 vodafone)", lambda: defterdar_app.delete_expense(seeded["u1_vodafone"]["id"], user_id="user_2")),
            ("DELETE /api/expenses (u2 ortak)", lambda: defterdar_app.delete_expense(seeded["u2_ortak"]["id"], user_id="user_2")),
            # Gelir, maaş, banka kesintisi
            ("POST /api/incomes", lambda: defterdar_app.add_income(defterdar_app.IncomeCreate(date=self.today, title="X", amount=100.0), user_id="user_2")),
            ("POST /api/payroll", lambda: defterdar_app.add_payroll_with_kmh(defterdar_app.PayrollWithBankDeductionCreate(date=self.today, net_received=100.0), user_id="user_2")),
            ("PUT /api/incomes", lambda: defterdar_app.update_income(seeded["inc"]["id"], defterdar_app.IncomeUpdate(amount=1.0), user_id="user_2")),
            ("DELETE /api/incomes", lambda: defterdar_app.delete_income(seeded["inc"]["id"], user_id="user_2")),
            ("POST /api/bank-deductions", lambda: defterdar_app.add_bank_deduction(defterdar_app.BankDeductionCreate(date=self.today, title="X", amount=10.0), user_id="user_2")),
            ("PUT /api/bank-deductions", lambda: defterdar_app.update_bank_deduction(seeded["ded"]["id"], defterdar_app.BankDeductionUpdate(amount=1.0), user_id="user_2")),
            ("DELETE /api/bank-deductions", lambda: defterdar_app.delete_bank_deduction(seeded["ded"]["id"], user_id="user_2")),
            # Kredi kartları & elden/altın borçları & kurlar
            ("POST /api/credit-cards", lambda: defterdar_app.add_credit_card(defterdar_app.CreditCardCreate(card_name="X", bank_name="B", statement_debt=10.0), user_id="user_2")),
            ("POST /api/credit-cards/pay", lambda: defterdar_app.pay_credit_card(seeded["cc"]["id"], defterdar_app.DebtPaymentInput(amount=10.0), user_id="user_2")),
            ("PUT /api/credit-cards", lambda: defterdar_app.update_credit_card(seeded["cc"]["id"], defterdar_app.CreditCardUpdate(statement_debt=1.0), user_id="user_2")),
            ("DELETE /api/credit-cards", lambda: defterdar_app.delete_credit_card(seeded["cc"]["id"], user_id="user_2")),
            ("POST /api/hand-debts", lambda: defterdar_app.add_hand_debt(defterdar_app.HandDebtCreate(creditor="X", borrowed_amount=1.0, borrow_date=self.today), user_id="user_2")),
            ("POST /api/hand-debts/pay", lambda: defterdar_app.pay_hand_debt(seeded["hd"]["id"], defterdar_app.DebtPaymentInput(amount=1.0), user_id="user_2")),
            ("PUT /api/hand-debts", lambda: defterdar_app.update_hand_debt(seeded["hd"]["id"], defterdar_app.HandDebtUpdate(borrowed_amount=1.0), user_id="user_2")),
            ("DELETE /api/hand-debts", lambda: defterdar_app.delete_hand_debt(seeded["hd"]["id"], user_id="user_2")),
            ("PUT /api/gold-prices", lambda: defterdar_app.update_gold_prices(defterdar_app.GoldPricesUpdate(gram_24=1, gram_22=1, ceyrek=1, yarim=1, tam=1, cumhuriyet=1, usd=1, eur=1), user_id="user_2")),
            ("GET /api/gold-prices/live", lambda: defterdar_app.get_live_gold_prices(user_id="user_2")),
            # Hedefler, bütçeler, tekrarlayan işlemler
            ("POST /api/goals", lambda: defterdar_app.create_goal(defterdar_app.GoalCreate(title="X", target_amount=100.0), user_id="user_2")),
            ("PUT /api/goals", lambda: defterdar_app.update_goal(seeded["goal"]["id"], defterdar_app.GoalUpdate(title="Y"), user_id="user_2")),
            ("DELETE /api/goals", lambda: defterdar_app.delete_goal(seeded["goal"]["id"], user_id="user_2")),
            ("PUT /api/budgets", lambda: defterdar_app.update_budgets(defterdar_app.BudgetsUpdate(budgets={"grp_food": 1.0}), user_id="user_2")),
            ("POST /api/recurring", lambda: defterdar_app.add_recurring(defterdar_app.RecurringCreate(kind="expense", title="X", amount=10.0), user_id="user_2")),
            ("DELETE /api/recurring", lambda: defterdar_app.delete_recurring(seeded["rec"]["id"], user_id="user_2")),
            ("POST /api/recurring/apply", lambda: defterdar_app.apply_recurring(seeded["rec"]["id"], defterdar_app.RecurringApply(), user_id="user_2")),
            # Aidat & mahsuplaşma
            ("POST /api/aidat", lambda: defterdar_app.add_aidat_month(defterdar_app.AidatCreate(month_key="2026-01", amount=500.0), user_id="user_2")),
            ("POST /api/aidat/pay", lambda: defterdar_app.mark_aidat_paid(seeded["aidat"]["id"], user_id="user_2")),
            ("PUT /api/aidat", lambda: defterdar_app.update_aidat(seeded["aidat"]["id"], defterdar_app.AidatUpdate(amount=1.0), user_id="user_2")),
            ("DELETE /api/aidat", lambda: defterdar_app.delete_aidat(seeded["aidat"]["id"], user_id="user_2")),
            ("POST /api/settlements", lambda: defterdar_app.add_settlement(defterdar_app.SettlementCreate(cycle_start=self.today, amount=50.0), user_id="user_2")),
            # Kategoriler & özel kayıtlar & GitHub yedek
            ("POST /api/categories", lambda: defterdar_app.add_category_or_tab(defterdar_app.CategoryAddInput(group="expenses", name="Yeni"), user_id="user_2")),
            ("PUT /api/categories/reorder", lambda: defterdar_app.reorder_categories(defterdar_app.CategoryReorderInput(group="expenses", categories=["Market"]), user_id="user_2")),
            ("POST /api/categories/toggle-hide", lambda: defterdar_app.toggle_hide_category(defterdar_app.CategoryAddInput(group="expenses", name="Market"), user_id="user_2")),
            ("POST /api/custom-entries", lambda: defterdar_app.add_custom_entry(defterdar_app.CustomEntryCreate(tab_name="Özel", date=self.today, title="X", amount=10.0), user_id="user_2")),
            ("DELETE /api/custom-entries", lambda: defterdar_app.delete_custom_entry(seeded["cst"]["id"], user_id="user_2")),
            ("POST /api/github-sync", lambda: defterdar_app.sync_to_github(user_id="user_2")),
        ]

        for label, fn in calls:
            with self.subTest(endpoint=label):
                with self.assertRaises(HTTPException) as ctx:
                    fn()
                self.assertEqual(ctx.exception.status_code, 403)

        # Hiçbir reddedilen çağrı defteri değiştirmemiş olmalı
        after_snapshot = json.dumps(storage.load_ledger(), sort_keys=True)
        self.assertEqual(before_snapshot, after_snapshot)

    def test_user2_session_revoked_when_disabled_or_pin_changed(self):
        self._seed_full_ledger()

        resp = Response()
        login = defterdar_app.auth_login(
            defterdar_app.PinLoginInput(pin="2468", user_id="user_2"),
            resp,
        )
        self.assertEqual(login["user_id"], "user_2")
        token = next(t for t, uid in defterdar_app.ACTIVE_SESSIONS.items() if uid == "user_2")
        self.assertEqual(defterdar_app.get_current_user_id(defterdar_session=token), "user_2")

        # 1. kullanıcı 2. kullanıcıyı kapatınca mevcut oturum düşer
        defterdar_app.update_security_settings(
            defterdar_app.SecuritySettingsUpdate(user_2_enabled=False),
            user_id="user_1",
        )
        with self.assertRaises(HTTPException) as ctx:
            defterdar_app.get_current_user_id(defterdar_session=token)
        self.assertEqual(ctx.exception.status_code, 401)

        # Yeniden aç + giriş yap + PIN değiştir -> eski oturum düşer
        defterdar_app.update_security_settings(
            defterdar_app.SecuritySettingsUpdate(user_2_enabled=True),
            user_id="user_1",
        )
        defterdar_app.auth_login(
            defterdar_app.PinLoginInput(pin="2468", user_id="user_2"),
            Response(),
        )
        token2 = next(t for t, uid in defterdar_app.ACTIVE_SESSIONS.items() if uid == "user_2")
        defterdar_app.update_security_settings(
            defterdar_app.SecuritySettingsUpdate(user_2_new_pin="3579"),
            user_id="user_1",
        )
        with self.assertRaises(HTTPException) as ctx:
            defterdar_app.get_current_user_id(defterdar_session=token2)
        self.assertEqual(ctx.exception.status_code, 401)

    def test_every_api_route_is_explicitly_classified(self):
        """Yeni eklenen bir API ucu yetki sınıflandırması dışında kalmamalı."""
        allowed_for_user2_or_public = {
            ("GET", "/"),
            ("GET", "/api/auth/status"),
            ("POST", "/api/auth/login"),
            ("POST", "/api/auth/logout"),
            ("GET", "/api/ledger"),
            ("GET", "/api/uploads/{filename}"),
            ("POST", "/api/expenses"),
            ("POST", "/api/receipts/bulk"),
            ("POST", "/api/parse-pdf"),
            ("GET", "/api/app/latest-release"),
            ("GET", "/api/app/download-apk/{tag}"),
            ("GET", "/api/recovery"),
            ("POST", "/api/recovery/restore"),
        }
        owner_only = {
            ("PUT", "/api/auth/settings"),
            ("GET", "/api/settings"),
            ("POST", "/api/settings/reset"),
            ("GET", "/api/settings/export"),
            ("POST", "/api/settings/import"),
            ("PUT", "/api/expenses/{item_id}"),
            ("POST", "/api/expenses/{item_id}/toggle-scope"),
            ("DELETE", "/api/expenses/{item_id}"),
            ("POST", "/api/incomes"),
            ("POST", "/api/payroll"),
            ("PUT", "/api/incomes/{item_id}"),
            ("DELETE", "/api/incomes/{item_id}"),
            ("POST", "/api/bank-deductions"),
            ("PUT", "/api/bank-deductions/{item_id}"),
            ("DELETE", "/api/bank-deductions/{item_id}"),
            ("POST", "/api/credit-cards"),
            ("POST", "/api/credit-cards/{card_id}/pay"),
            ("PUT", "/api/credit-cards/{card_id}"),
            ("DELETE", "/api/credit-cards/{card_id}"),
            ("POST", "/api/hand-debts"),
            ("POST", "/api/hand-debts/{debt_id}/pay"),
            ("PUT", "/api/hand-debts/{debt_id}"),
            ("DELETE", "/api/hand-debts/{debt_id}"),
            ("PUT", "/api/gold-prices"),
            ("GET", "/api/gold-prices/live"),
            ("POST", "/api/goals"),
            ("PUT", "/api/goals/{goal_id}"),
            ("DELETE", "/api/goals/{goal_id}"),
            ("PUT", "/api/budgets"),
            ("POST", "/api/recurring"),
            ("DELETE", "/api/recurring/{rec_id}"),
            ("POST", "/api/recurring/{rec_id}/apply"),
            ("POST", "/api/aidat"),
            ("POST", "/api/aidat/{aidat_id}/pay"),
            ("PUT", "/api/aidat/{aidat_id}"),
            ("DELETE", "/api/aidat/{aidat_id}"),
            ("POST", "/api/settlements"),
            ("POST", "/api/categories"),
            ("PUT", "/api/categories/reorder"),
            ("POST", "/api/categories/toggle-hide"),
            ("POST", "/api/custom-entries"),
            ("DELETE", "/api/custom-entries/{entry_id}"),
            ("POST", "/api/github-sync"),
        }
        registered = set()
        for route in defterdar_app.app.routes:
            path = getattr(route, "path", "")
            methods = getattr(route, "methods", None) or set()
            if path.startswith("/api/") or path == "/":
                for m in methods:
                    if m in {"GET", "POST", "PUT", "DELETE", "PATCH"}:
                        registered.add((m, path))

        self.assertEqual(registered, allowed_for_user2_or_public | owner_only)


if __name__ == "__main__":
    unittest.main()
