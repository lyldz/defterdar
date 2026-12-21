"""H3 — Mahsuplaşma yönü ve 2. kullanıcı kapalıyken paylaşım davranışı testleri."""

import copy
import shutil
import tempfile
import unittest
from datetime import date, datetime
from pathlib import Path
from unittest.mock import patch

from fastapi import HTTPException

import accounting
import app as defterdar_app
import storage


def _make_users(user_2_enabled: bool = True):
    return [
        {"id": "user_1", "name": "Ben (1. Kullanıcı)", "role": "owner", "color": "#3b82f6"},
        {
            "id": "user_2",
            "name": "Ortak Kişi (2. Kullanıcı)",
            "role": "partner",
            "color": "#10b981",
            "enabled": user_2_enabled,
        },
    ]


def _make_ledger(
    expenses=None,
    settlements=None,
    user_2_enabled: bool = True,
    users_override=None,
):
    ledger = storage.ensure_defaults({})
    if users_override is not None:
        ledger["settings"]["users"] = users_override
    else:
        ledger["settings"]["users"] = _make_users(user_2_enabled=user_2_enabled)
    ledger["expenses"] = expenses or []
    ledger["settlements"] = settlements or []
    return ledger


class SettlementDirectionTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_h3_test_"))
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
        self.cycle_start, self.cycle_end, self.cycle_label = accounting.get_15_to_14_cycle(
            datetime.strptime(self.today, "%Y-%m-%d")
        )

    def tearDown(self):
        defterdar_app.ACTIVE_SESSIONS.clear()
        for p in self.patchers:
            p.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def _ortak_expense(self, paid_by: str, amount: float, dt: str = None):
        return {
            "id": f"exp_{paid_by}_{amount}",
            "date": dt or self.today,
            "merchant": "Market",
            "item_name": "Alışveriş",
            "category": "Market",
            "expense_scope": "ortak",
            "paid_by": paid_by,
            "payment_method": "Nakit",
            "total_price": amount,
        }

    def test_u2_to_u1_payment_settles_u2_debt(self):
        ledger = _make_ledger(
            expenses=[self._ortak_expense("user_1", 1000.0)],
            settlements=[
                {
                    "id": "stl_1",
                    "cycle_start": self.cycle_start,
                    "amount": 500.0,
                    "from_user": "user_2",
                    "to_user": "user_1",
                }
            ],
            user_2_enabled=True,
        )
        _, summary = accounting.compute_summary(ledger, selected_cycle_start=self.cycle_start)
        stl = summary["settlement"]
        self.assertTrue(stl["enabled"])
        self.assertEqual(stl["per_person_share"], 500.0)
        self.assertEqual(stl["settled_amount"], 500.0)
        self.assertEqual(stl["net_balance"], 0.0)
        self.assertIn("denk", stl["summary_text"])

    def test_wrong_direction_u1_to_u2_increases_u2_debt_instead_of_zeroing(self):
        """user_2 zaten 500 borçluyken user_1 -> user_2 500 öderse borç 0 değil +1000 olmalı."""
        ledger = _make_ledger(
            expenses=[self._ortak_expense("user_1", 1000.0)],
            settlements=[
                {
                    "id": "stl_wrong_dir",
                    "cycle_start": self.cycle_start,
                    "amount": 500.0,
                    "from_user": "user_1",
                    "to_user": "user_2",
                }
            ],
            user_2_enabled=True,
        )
        _, summary = accounting.compute_summary(ledger, selected_cycle_start=self.cycle_start)
        stl = summary["settlement"]
        self.assertEqual(stl["settled_amount"], -500.0)
        self.assertEqual(stl["net_balance"], 1000.0)
        self.assertIn("2. Kullanıcı → 1. Kullanıcıya", stl["summary_text"])
        self.assertIn("1,000.00", stl["summary_text"])

    def test_u1_to_u2_payment_settles_u1_debt(self):
        """user_1 500 borçluyken user_1 -> user_2 500 öderse bakiye sıfırlanmalı."""
        ledger = _make_ledger(
            expenses=[self._ortak_expense("user_2", 1000.0)],
            settlements=[
                {
                    "id": "stl_u1_pays",
                    "cycle_start": self.cycle_start,
                    "amount": 500.0,
                    "from_user": "user_1",
                    "to_user": "user_2",
                }
            ],
            user_2_enabled=True,
        )
        _, summary = accounting.compute_summary(ledger, selected_cycle_start=self.cycle_start)
        stl = summary["settlement"]
        self.assertEqual(stl["settled_amount"], -500.0)
        self.assertEqual(stl["net_balance"], 0.0)
        self.assertIn("denk", stl["summary_text"])

    def test_overpayment_reverses_balance_both_directions(self):
        # 1) user_2 500 borçluyken 700 öderse -> artık user_1, user_2'ye 200 borçlu
        ledger1 = _make_ledger(
            expenses=[self._ortak_expense("user_1", 1000.0)],
            settlements=[
                {
                    "id": "stl_over_u2",
                    "cycle_start": self.cycle_start,
                    "amount": 700.0,
                    "from_user": "user_2",
                    "to_user": "user_1",
                }
            ],
            user_2_enabled=True,
        )
        _, s1 = accounting.compute_summary(ledger1, selected_cycle_start=self.cycle_start)
        self.assertEqual(s1["settlement"]["net_balance"], -200.0)
        self.assertIn("1. Kullanıcı → 2. Kullanıcıya", s1["settlement"]["summary_text"])
        self.assertIn("200.00", s1["settlement"]["summary_text"])

        # 2) user_1 500 borçluyken 700 öderse -> artık user_2, user_1'e 200 borçlu
        ledger2 = _make_ledger(
            expenses=[self._ortak_expense("user_2", 1000.0)],
            settlements=[
                {
                    "id": "stl_over_u1",
                    "cycle_start": self.cycle_start,
                    "amount": 700.0,
                    "from_user": "user_1",
                    "to_user": "user_2",
                }
            ],
            user_2_enabled=True,
        )
        _, s2 = accounting.compute_summary(ledger2, selected_cycle_start=self.cycle_start)
        self.assertEqual(s2["settlement"]["net_balance"], 200.0)
        self.assertIn("2. Kullanıcı → 1. Kullanıcıya", s2["settlement"]["summary_text"])
        self.assertIn("200.00", s2["settlement"]["summary_text"])

    def test_mixed_bidirectional_settlements_and_other_cycle_ignored(self):
        ledger = _make_ledger(
            expenses=[
                self._ortak_expense("user_1", 1200.0),
                self._ortak_expense("user_2", 200.0),
            ],
            settlements=[
                {
                    "id": "stl_a",
                    "cycle_start": self.cycle_start,
                    "amount": 300.0,
                    "from_user": "user_2",
                    "to_user": "user_1",
                },
                {
                    "id": "stl_b",
                    "cycle_start": self.cycle_start,
                    "amount": 100.0,
                    "from_user": "user_1",
                    "to_user": "user_2",
                },
                {
                    "id": "stl_other_cycle",
                    "cycle_start": "2020-01-15",
                    "amount": 999.0,
                    "from_user": "user_2",
                    "to_user": "user_1",
                },
            ],
            user_2_enabled=True,
        )
        # total_shared = 1400, per_share = 700, raw_diff = 1200 - 700 = +500
        # net_settled = 300 - 100 = +200 -> net_balance = 500 - 200 = +300
        _, summary = accounting.compute_summary(ledger, selected_cycle_start=self.cycle_start)
        stl = summary["settlement"]
        self.assertEqual(stl["user_2_to_user_1_settled"], 300.0)
        self.assertEqual(stl["user_1_to_user_2_settled"], 100.0)
        self.assertEqual(stl["settled_amount"], 200.0)
        self.assertEqual(stl["net_balance"], 300.0)

    def test_legacy_missing_direction_records_and_no_mutation(self):
        """Yön alanı eksik eski kayıtlar dönüştürülmeden okunmalı:
        - İkisi de eksik -> user_2 -> user_1
        - Tek taraf verilmiş -> karşı kullanıcı çıkarılır
        - Kendine transfer / bilinmeyen kullanıcı -> yok sayılır
        """
        original_settlements = [
            {"id": "stl_legacy_both_missing", "cycle_start": self.cycle_start, "amount": 200.0},
            {"id": "stl_legacy_from_only", "cycle_start": self.cycle_start, "amount": 100.0, "from_user": "user_1"},
            {"id": "stl_legacy_to_only", "cycle_start": self.cycle_start, "amount": 50.0, "to_user": "user_1"},
            {"id": "stl_self", "cycle_start": self.cycle_start, "amount": 400.0, "from_user": "user_1", "to_user": "user_1"},
            {"id": "stl_unknown", "cycle_start": self.cycle_start, "amount": 300.0, "from_user": "ghost", "to_user": "user_1"},
        ]
        snapshot_before = copy.deepcopy(original_settlements)
        ledger = _make_ledger(
            expenses=[self._ortak_expense("user_1", 1000.0)],
            settlements=original_settlements,
            user_2_enabled=True,
        )
        safe_ledger, summary = accounting.compute_summary(ledger, selected_cycle_start=self.cycle_start)
        stl = summary["settlement"]
        # u2->u1: 200 (both missing) + 50 (to_user=user_1) = 250
        # u1->u2: 100 (from_user=user_1)
        # net_settled = 250 - 100 = 150; raw_diff = 500 -> net_balance = 350
        self.assertEqual(stl["user_2_to_user_1_settled"], 250.0)
        self.assertEqual(stl["user_1_to_user_2_settled"], 100.0)
        self.assertEqual(stl["settled_amount"], 150.0)
        self.assertEqual(stl["net_balance"], 350.0)
        # Kayıtlı veri dönüştürülmemeli
        self.assertEqual(ledger["settlements"], snapshot_before)
        self.assertEqual(safe_ledger["settlements"], snapshot_before)

    def test_user2_disabled_disables_sharing_calculation(self):
        """2. kullanıcı kapalıyken harcamalar yarı yarıya bölünmemeli, bakiye 0 olmalı."""
        ledger = _make_ledger(
            expenses=[self._ortak_expense("user_1", 1000.0)],
            settlements=[
                {
                    "id": "stl_old",
                    "cycle_start": self.cycle_start,
                    "amount": 200.0,
                    "from_user": "user_2",
                    "to_user": "user_1",
                }
            ],
            user_2_enabled=False,
        )
        _, summary = accounting.compute_summary(ledger, selected_cycle_start=self.cycle_start)
        # Döngü toplamları korunur
        self.assertEqual(summary["cycle_total"], 1000.0)
        self.assertEqual(summary["cycle_ortak_total"], 1000.0)
        # Paylaşım / mahsuplaşma hesaplanmaz
        stl = summary["settlement"]
        self.assertFalse(stl["enabled"])
        self.assertEqual(stl["total_shared"], 0.0)
        self.assertEqual(stl["per_person_share"], 0.0)
        self.assertEqual(stl["settled_amount"], 0.0)
        self.assertEqual(stl["net_balance"], 0.0)
        self.assertIn("kapalı", stl["summary_text"].lower())

        # previous_closing de 2. kullanıcı kapalı kuralına uymalı
        self.assertFalse(summary["previous_closing"]["settlement"]["enabled"])
        self.assertEqual(summary["previous_closing"]["settlement"]["per_person_share"], 0.0)
        self.assertEqual(summary["previous_closing"]["settlement"]["net_balance"], 0.0)

    def test_user2_missing_from_users_disables_sharing(self):
        ledger = _make_ledger(
            expenses=[self._ortak_expense("user_1", 800.0)],
            users_override=[{"id": "user_1", "name": "Ben", "role": "owner", "color": "#3b82f6"}],
        )
        _, summary = accounting.compute_summary(ledger, selected_cycle_start=self.cycle_start)
        stl = summary["settlement"]
        self.assertFalse(stl["enabled"])
        self.assertEqual(stl["per_person_share"], 0.0)
        self.assertEqual(stl["net_balance"], 0.0)

    def test_api_add_settlement_validation_and_direction(self):
        storage.load_ledger()
        defterdar_app.update_security_settings(
            defterdar_app.SecuritySettingsUpdate(user_2_enabled=True),
            user_id="user_1",
        )
        defterdar_app.add_expense(
            defterdar_app.ExpenseItemCreate(
                date=self.today,
                merchant="Market",
                item_name="Erzak",
                category="Market",
                expense_scope="ortak",
                paid_by="user_2",
                payment_method="Nakit",
                quantity=1,
                unit_price=1000.0,
            ),
            user_id="user_1",
        )

        # Geçersiz yön ve tutar reddedilmeli
        with self.assertRaises(HTTPException) as ctx_same:
            defterdar_app.add_settlement(
                defterdar_app.SettlementCreate(
                    cycle_start=self.cycle_start,
                    amount=100.0,
                    from_user="user_1",
                    to_user="user_1",
                ),
                user_id="user_1",
            )
        self.assertEqual(ctx_same.exception.status_code, 400)

        with self.assertRaises(HTTPException) as ctx_zero:
            defterdar_app.add_settlement(
                defterdar_app.SettlementCreate(
                    cycle_start=self.cycle_start,
                    amount=0.0,
                    from_user="user_1",
                    to_user="user_2",
                ),
                user_id="user_1",
            )
        self.assertEqual(ctx_zero.exception.status_code, 400)

        # Borç user_1 → user_2 500. Borçtan büyük mahsuplaşma (600) reddedilir.
        with self.assertRaises(HTTPException) as ctx_over:
            defterdar_app.add_settlement(
                defterdar_app.SettlementCreate(
                    cycle_start=self.cycle_start, amount=600.0, from_user="user_1", to_user="user_2"),
                user_id="user_1",
            )
        self.assertEqual(ctx_over.exception.status_code, 422)
        # Ters yönde (user_2 → user_1) borç olmadığı için o yön de reddedilir.
        with self.assertRaises(HTTPException) as ctx_wrong:
            defterdar_app.add_settlement(
                defterdar_app.SettlementCreate(
                    cycle_start=self.cycle_start, amount=100.0, from_user="user_2", to_user="user_1"),
                user_id="user_1",
            )
        self.assertEqual(ctx_wrong.exception.status_code, 422)
        self.assertEqual(storage.load_ledger().get("settlements", []), [])

        # Tam borç (500) kabul edilir ve hesap denk olur.
        res = defterdar_app.add_settlement(
            defterdar_app.SettlementCreate(
                cycle_start=self.cycle_start, amount=500.0, from_user="user_1", to_user="user_2"),
            user_id="user_1",
        )
        self.assertEqual(res["summary"]["settlement"]["net_balance"], 0.0)

if __name__ == "__main__":
    unittest.main()
