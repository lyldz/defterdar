import json
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import accounting
import app as defterdar_app
import settings_schema
import storage
from fastapi.testclient import TestClient


class DefterdarSettingsTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp_dir = Path(self._tmp.name)
        self.data_file = self.tmp_dir / "defterdar.json"
        self.backups_dir = self.tmp_dir / "backups"
        self.closings_dir = self.tmp_dir / "closings"
        self.backups_dir.mkdir(parents=True, exist_ok=True)
        self.closings_dir.mkdir(parents=True, exist_ok=True)
        self._p1 = mock.patch.object(storage, "DATA_FILE", self.data_file)
        self._p2 = mock.patch.object(storage, "BACKUPS_DIR", self.backups_dir)
        self._p3 = mock.patch.object(storage, "CLOSINGS_DIR", self.closings_dir)
        self._p1.start()
        self._p2.start()
        self._p3.start()
        defterdar_app.ACTIVE_SESSIONS.clear()

    def tearDown(self):
        self._p3.stop()
        self._p2.stop()
        self._p1.stop()
        self._tmp.cleanup()

    def test_all_scalar_defaults_present_and_sanitized(self):
        ledger = storage.load_ledger()
        st = ledger["settings"]
        for key, default_val in settings_schema.DEFAULT_SETTINGS.items():
            self.assertIn(key, st, f"Missing setting key: {key}")
            self.assertEqual(st[key], default_val)
        self.assertEqual(len(settings_schema.CONFIG_KEYS), 21)

    def test_all_boolean_toggles_flip_and_persist(self):
        bool_keys = [k for k, v in settings_schema.DEFAULT_SETTINGS.items() if isinstance(v, bool)]
        self.assertGreaterEqual(len(bool_keys), 9)

        ledger = storage.load_ledger()
        flipped = {k: (not ledger["settings"][k]) for k in bool_keys}
        ledger["settings"] = settings_schema.sanitize_settings(flipped, ledger["settings"])
        storage.save_ledger(ledger)

        reloaded = storage.load_ledger()["settings"]
        for k in bool_keys:
            self.assertEqual(reloaded[k], flipped[k], f"Boolean toggle did not persist: {k}")

        # Flip back
        restored = {k: (not reloaded[k]) for k in bool_keys}
        ledger["settings"] = settings_schema.sanitize_settings(restored, reloaded)
        storage.save_ledger(ledger)
        reloaded2 = storage.load_ledger()["settings"]
        for k in bool_keys:
            self.assertEqual(reloaded2[k], settings_schema.DEFAULT_SETTINGS[k])

    def test_json_export_import_and_reset_preserves_users(self):
        ledger = storage.load_ledger()
        orig_pin_hash = ledger["settings"]["users"][0]["pin_hash"]
        custom = {
            "app_name": "Özel Defterdar",
            "currency": "EUR",
            "opening_balance": 12345.67,
            "monthly_aidat_amount": 850.0,
            "privacy_mode_default": True,
            "auto_lock_minutes": 15,
            "lock_enabled": False,
            "cycle_start_day": 1,
            "auto_daily_backup": False,
            "auto_closing_snapshot": False,
            "show_morning_closing_banner": False,
            "enforce_special_rules": False,
            "default_expense_scope": "sahsi",
            "default_payment_method": "Nakit / Banka Hesabı",
            "session_max_age_days": 14,
            "ocr_auto_crop": False,
            "ocr_auto_rotate": False,
            "ocr_target_short_edge": 1200,
            "default_chart_range": "monthly",
            "toast_duration_ms": 5000,
            "confirm_before_delete": False,
        }
        ledger["settings"] = settings_schema.sanitize_settings(custom, ledger["settings"])
        storage.save_ledger(ledger)

        raw = settings_schema.export_settings_json(ledger["settings"])
        self.assertNotIn("pin_hash", raw)
        parsed_obj = json.loads(raw)
        self.assertEqual(parsed_obj["format"], "defterdar-settings")

        # Reset to defaults
        ledger["settings"] = settings_schema.reset_scalar_settings(ledger["settings"])
        storage.save_ledger(ledger)
        after_reset = storage.load_ledger()["settings"]
        self.assertEqual(after_reset["currency"], "TRY")
        self.assertEqual(after_reset["cycle_start_day"], 15)
        self.assertEqual(after_reset["users"][0]["pin_hash"], orig_pin_hash)

        # Import back
        imported, err = settings_schema.parse_settings_json(raw, after_reset)
        self.assertEqual(err, "")
        self.assertIsNotNone(imported)
        for k, v in custom.items():
            self.assertEqual(imported[k], v, f"Import mismatch for {k}")
        self.assertEqual(imported["users"][0]["pin_hash"], orig_pin_hash)

    def test_extreme_and_invalid_values_never_crash(self):
        bad = {
            "app_name": "   ",
            "currency": "BTC",
            "opening_balance": float("nan"),
            "monthly_aidat_amount": -500,
            "privacy_mode_default": "not-a-bool",
            "auto_lock_minutes": 0,
            "lock_enabled": None,
            "cycle_start_day": 99,
            "default_expense_scope": "invalid",
            "default_payment_method": "Bitcoin",
            "session_max_age_days": -10,
            "ocr_target_short_edge": 99999,
            "default_chart_range": "yearly",
            "toast_duration_ms": 10,
        }
        clean = settings_schema.sanitize_settings(bad, {})
        self.assertEqual(clean["app_name"], "Defterdar")
        self.assertEqual(clean["currency"], "TRY")
        self.assertEqual(clean["opening_balance"], 0.0)
        self.assertEqual(clean["monthly_aidat_amount"], 0.0)
        self.assertFalse(clean["privacy_mode_default"])
        self.assertEqual(clean["auto_lock_minutes"], 1)
        self.assertTrue(clean["lock_enabled"])
        self.assertEqual(clean["cycle_start_day"], 31)
        self.assertEqual(clean["default_expense_scope"], "ortak")
        self.assertEqual(clean["default_payment_method"], "Kredi Kartı")
        self.assertEqual(clean["session_max_age_days"], 1)
        self.assertEqual(clean["ocr_target_short_edge"], 1600)
        self.assertEqual(clean["default_chart_range"], "daily")
        self.assertEqual(clean["toast_duration_ms"], 1500)

        # Invalid JSON import fails gracefully
        parsed, err = settings_schema.parse_settings_json("{bad json", {})
        self.assertIsNone(parsed)
        self.assertTrue(bool(err))

    def test_corrupt_ledger_has_recovery_status_and_api_error(self):
        self.data_file.write_text("{broken", encoding="utf-8")
        with self.assertRaises(storage.LedgerCorruptError):
            storage.load_ledger()

        with TestClient(defterdar_app.app) as client:
            response = client.get("/api/settings")
            recovery = client.get("/api/recovery")

        self.assertEqual(response.status_code, 503)
        self.assertIn("/api/recovery", response.json()["detail"])
        self.assertEqual(recovery.status_code, 200)
        self.assertEqual(recovery.json()["status"], "recovery_required")

    def test_backup_failure_is_reported_without_overwriting_ledger(self):
        ledger = storage.load_ledger()
        ledger["settings"]["lock_enabled"] = False
        ledger["settings"]["auto_daily_backup"] = False
        storage.save_ledger(ledger)
        ledger["settings"]["auto_daily_backup"] = True
        storage._atomic_write_json(self.data_file, ledger)
        original = self.data_file.read_bytes()

        with mock.patch.object(storage, "_atomic_write_bytes", side_effect=OSError("disk full")):
            with TestClient(defterdar_app.app) as client:
                response = client.put("/api/auth/settings", json={"app_name": "Yeni ad"})

        self.assertEqual(response.status_code, 503)
        self.assertIn("yedek", response.json()["detail"].lower())
        self.assertEqual(self.data_file.read_bytes(), original)

    def test_owner_can_restore_only_a_valid_backup_when_ledger_is_corrupt(self):
        ledger = storage.load_ledger()
        storage.save_ledger(ledger)
        backups = storage.list_ledger_backups()
        self.assertTrue(backups)
        self.data_file.write_text("{broken", encoding="utf-8")

        with TestClient(defterdar_app.app) as client:
            wrong_pin = client.post(
                "/api/recovery/restore",
                json={"backup_name": backups[0], "pin": "9999"},
            )
            response = client.post(
                "/api/recovery/restore",
                json={"backup_name": backups[0], "pin": "0000"},
            )

        self.assertEqual(wrong_pin.status_code, 401)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["status"], "ok")
        self.assertNotIn("ledger", response.json())
        self.assertTrue(storage.load_ledger()["settings"]["users"])
        self.assertEqual(len(list(self.backups_dir.glob("defterdar_corrupt_*.json"))), 1)

    def test_recovery_rejects_backup_with_invalid_ledger_shape(self):
        self.data_file.write_text("{broken", encoding="utf-8")
        invalid_backup = self.backups_dir / "defterdar_2026-12-16.json"
        invalid_backup.write_text("[]", encoding="utf-8")

        with TestClient(defterdar_app.app) as client:
            response = client.post(
                "/api/recovery/restore",
                json={"backup_name": invalid_backup.name, "pin": "0000"},
            )

        self.assertEqual(response.status_code, 400)
        self.assertEqual(self.data_file.read_text(encoding="utf-8"), "{broken")

    def test_cycle_start_day_and_api_endpoints_reactive(self):
        from datetime import datetime

        s1, e1, _ = accounting.get_15_to_14_cycle(datetime(2026, 11, 20), cycle_start_day=15)
        self.assertEqual((s1, e1), ("2026-11-15", "2026-12-14"))

        s2, e2, _ = accounting.get_15_to_14_cycle(datetime(2026, 11, 20), cycle_start_day=1)
        self.assertEqual((s2, e2), ("2026-11-01", "2026-11-30"))

        # 31st across July (31 days) & February (28 days) never crashes or overlaps
        s3, e3, _ = accounting.get_15_to_14_cycle(datetime(2026, 7, 31), cycle_start_day=31)
        self.assertEqual((s3, e3), ("2026-07-31", "2026-08-30"))
        s4, e4, _ = accounting.get_15_to_14_cycle(datetime(2026, 2, 28), cycle_start_day=31)
        self.assertEqual((s4, e4), ("2026-02-28", "2026-03-30"))

        # Test direct FastAPI handlers with lock_enabled toggled
        payload = defterdar_app.SecuritySettingsUpdate(
            cycle_start_day=10,
            monthly_aidat_amount=750.0,
            lock_enabled=False,
            ocr_auto_crop=False,
            toast_duration_ms=4200,
        )
        res = defterdar_app.update_security_settings(payload, user_id="user_1")
        self.assertEqual(res["status"], "ok")
        self.assertEqual(res["ledger"]["settings"]["cycle_start_day"], 10)
        self.assertEqual(res["ledger"]["settings"]["monthly_aidat_amount"], 750.0)
        self.assertFalse(res["ledger"]["settings"]["lock_enabled"])

        # Export & Reset via handlers
        exported_resp = defterdar_app.export_settings_endpoint(user_id="user_1")
        exported_json = exported_resp.body.decode("utf-8")
        reset_res = defterdar_app.reset_settings_endpoint(user_id="user_1")
        self.assertEqual(reset_res["ledger"]["settings"]["cycle_start_day"], 15)
        self.assertTrue(reset_res["ledger"]["settings"]["lock_enabled"])

        imp_res = defterdar_app.import_settings_endpoint(
            defterdar_app.SettingsImportInput(raw_json=exported_json),
            user_id="user_1",
        )
        self.assertEqual(imp_res["ledger"]["settings"]["cycle_start_day"], 10)
        self.assertEqual(imp_res["ledger"]["settings"]["toast_duration_ms"], 4200)


if __name__ == "__main__":
    unittest.main()
