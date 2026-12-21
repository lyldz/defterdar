import json
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from unittest import mock

import app as defterdar_app
import storage
from fastapi.testclient import TestClient


class StorageRecoveryTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.tmp_dir = Path(self._tmp.name)
        self.data_file = self.tmp_dir / "defterdar.json"
        self.backups_dir = self.tmp_dir / "backups"
        self.closings_dir = self.tmp_dir / "closings"
        self.backups_dir.mkdir()
        self.closings_dir.mkdir()
        for name, value in (
            ("DATA_FILE", self.data_file),
            ("BACKUPS_DIR", self.backups_dir),
            ("CLOSINGS_DIR", self.closings_dir),
        ):
            patcher = mock.patch.object(storage, name, value)
            patcher.start()
            self.addCleanup(patcher.stop)
        defterdar_app.ACTIVE_SESSIONS.clear()

    def _write(self, path, payload):
        path.write_text(json.dumps(payload), encoding="utf-8")

    def test_recovery_lists_only_restorable_backups(self):
        self.data_file.write_text("{broken", encoding="utf-8")
        valid = storage.ensure_defaults({})
        self._write(self.backups_dir / "defterdar_2026-12-15.json", valid)
        (self.backups_dir / "defterdar_2026-12-16.json").write_text("{yarım", encoding="utf-8")
        self._write(self.backups_dir / "defterdar_2026-12-14.json", {"expenses": [1]})
        ownerless = storage.ensure_defaults({})
        ownerless["settings"]["users"] = ownerless["settings"]["users"][1:]
        self._write(self.backups_dir / "defterdar_2026-12-13.json", ownerless)

        with TestClient(defterdar_app.app) as client:
            body = client.get("/api/recovery").json()

        self.assertEqual(body["status"], "recovery_required")
        self.assertEqual(body["backups"], ["defterdar_2026-12-15.json"])

    def test_backup_symlink_cannot_escape_backup_directory(self):
        self.data_file.write_text("{broken", encoding="utf-8")
        outside = self.tmp_dir / "outside.json"
        self._write(outside, storage.ensure_defaults({}))
        name = "defterdar_2026-12-15.json"
        (self.backups_dir / name).symlink_to(outside)

        self.assertEqual(storage.list_ledger_backups(), [])
        with self.assertRaises(storage.InvalidLedgerBackupError):
            storage.restore_ledger_backup(name, "0000")
        self.assertEqual(self.data_file.read_text(encoding="utf-8"), "{broken")

    def test_deeply_nested_json_is_reported_as_corrupt(self):
        nested = "[" * 200_000
        self.data_file.write_text(nested, encoding="utf-8")
        (self.backups_dir / "defterdar_2026-12-15.json").write_text(nested, encoding="utf-8")

        with self.assertRaises(storage.LedgerCorruptError):
            storage.load_ledger()
        self.assertEqual(storage.list_ledger_backups(), [])

    def test_broken_daily_backup_is_set_aside_and_rewritten(self):
        ledger = storage.load_ledger()
        before = self.data_file.read_bytes()
        today = f"defterdar_{datetime.now().strftime('%Y-%m-%d')}.json"
        (self.backups_dir / today).write_text("{yarım", encoding="utf-8")

        ledger["expenses"].append({"id": "yeni", "date": "2026-12-15"})
        storage.save_ledger(ledger)

        self.assertEqual((self.backups_dir / today).read_bytes(), before)
        aside = list(self.backups_dir.glob("defterdar_corrupt_*.json"))
        self.assertEqual([p.read_text(encoding="utf-8") for p in aside], ["{yarım"])
        self.assertEqual(storage.load_ledger()["expenses"][0]["id"], "yeni")

    def test_backup_that_cannot_be_completed_is_not_offered(self):
        self.data_file.write_text("{broken", encoding="utf-8")
        name = "defterdar_2026-12-15.json"
        backup = storage.ensure_defaults({})
        backup["settings"]["deep"] = "DEEP"
        text = json.dumps(backup).replace('"DEEP"', "[" * 900 + "]" * 900)
        (self.backups_dir / name).write_text(text, encoding="utf-8")

        with TestClient(defterdar_app.app) as client:
            listed = client.get("/api/recovery").json()["backups"]
            restored = client.post(
                "/api/recovery/restore", json={"backup_name": name, "pin": "0000"}
            )

        self.assertEqual(listed, [])
        self.assertEqual(restored.status_code, 400)
        self.assertEqual(self.data_file.read_text(encoding="utf-8"), "{broken")
        self.assertEqual(list(self.backups_dir.glob("defterdar_corrupt_*.json")), [])

    def test_backup_that_cannot_be_written_back_is_not_offered(self):
        self.data_file.write_text("{broken", encoding="utf-8")
        name = "defterdar_2026-12-15.json"
        backup = storage.ensure_defaults({})
        backup["expenses"] = [{"id": "x", "date": "2026-12-01", "deep": "DEEP"}]
        text = json.dumps(backup).replace('"DEEP"', "[" * 1000 + "]" * 1000)
        (self.backups_dir / name).write_text(text, encoding="utf-8")

        self.assertEqual(storage.list_ledger_backups(), [])
        with self.assertRaises(storage.InvalidLedgerBackupError):
            storage.restore_ledger_backup(name, "0000")
        self.assertEqual(self.data_file.read_text(encoding="utf-8"), "{broken")

    def test_ownerless_daily_backup_is_rewritten(self):
        ledger = storage.load_ledger()
        today = f"defterdar_{datetime.now().strftime('%Y-%m-%d')}.json"
        (self.backups_dir / today).write_text("{}", encoding="utf-8")

        storage.save_ledger(ledger)

        self.assertEqual(storage.list_ledger_backups(), [today])
        aside = list(self.backups_dir.glob("defterdar_corrupt_*.json"))
        self.assertEqual([p.read_text(encoding="utf-8") for p in aside], ["{}"])

    def test_ownerless_ledger_does_not_pile_up_set_aside_backups(self):
        ledger = storage.ensure_defaults({})
        ledger["settings"]["users"] = ledger["settings"]["users"][1:]
        self._write(self.data_file, ledger)

        for _ in range(3):
            storage.save_ledger(ledger)

        self.assertEqual(list(self.backups_dir.glob("defterdar_corrupt_*.json")), [])

    def test_valid_daily_backup_is_not_replaced(self):
        ledger = storage.load_ledger()
        storage.save_ledger(ledger)
        backup = next(self.backups_dir.glob("defterdar_*.json"))
        first = backup.read_bytes()

        ledger["expenses"].append({"id": "yeni", "date": "2026-12-15"})
        storage.save_ledger(ledger)
        storage.save_ledger(ledger)

        self.assertEqual(backup.read_bytes(), first)
        self.assertEqual(list(self.backups_dir.glob("defterdar_corrupt_*.json")), [])


if __name__ == "__main__":
    unittest.main()
