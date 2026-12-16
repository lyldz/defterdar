import json
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from unittest import mock

import storage


class StorageRecoveryTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp_dir = Path(self._tmp.name)
        self.data_file = self.tmp_dir / "defterdar.json"
        self.backups_dir = self.tmp_dir / "backups"
        self.backups_dir.mkdir()
        self._data_patch = mock.patch.object(storage, "DATA_FILE", self.data_file)
        self._backups_patch = mock.patch.object(storage, "BACKUPS_DIR", self.backups_dir)
        self._data_patch.start()
        self._backups_patch.start()

    def tearDown(self):
        self._backups_patch.stop()
        self._data_patch.stop()
        self._tmp.cleanup()

    def test_corrupt_primary_has_explicit_recovery_status(self):
        self.data_file.write_text("{broken", encoding="utf-8")

        with self.assertRaises(storage.LedgerCorruptionError):
            storage.load_ledger()
        status = storage.get_ledger_recovery_status()
        self.assertEqual(status["status"], "corrupt")
        self.assertIn("bozuk", status["message"])

    def test_backup_listing_and_restore_validate_schema_and_preserve_corrupt_file(self):
        backup_name = "defterdar_2026-12-15.json"
        valid_backup = storage.ensure_defaults({})
        (self.backups_dir / backup_name).write_text(
            json.dumps(valid_backup), encoding="utf-8"
        )
        (self.backups_dir / "defterdar_2026-12-14.json").write_text(
            json.dumps({"expenses": [1]}), encoding="utf-8"
        )
        self.data_file.write_text("{broken", encoding="utf-8")

        self.assertEqual(storage.list_valid_backups(), [backup_name])
        archived_name = storage.restore_backup(backup_name)

        self.assertTrue(archived_name.startswith("defterdar_corrupt_"))
        self.assertEqual((self.backups_dir / archived_name).read_text(encoding="utf-8"), "{broken")
        self.assertEqual(storage.load_ledger()["expenses"], [])
        with self.assertRaises(storage.InvalidLedgerBackupError):
            storage.load_backup("../defterdar_2026-12-15.json")

    def test_backup_symlink_cannot_escape_backup_directory(self):
        outside_file = self.tmp_dir / "outside.json"
        outside_file.write_text(json.dumps(storage.ensure_defaults({})), encoding="utf-8")
        (self.backups_dir / "defterdar_2026-12-15.json").symlink_to(outside_file)

        with self.assertRaises(storage.InvalidLedgerBackupError):
            storage.load_backup("defterdar_2026-12-15.json")

    def test_daily_backup_failure_aborts_primary_write(self):
        initial = {"settings": {"auto_daily_backup": False}, "expenses": []}
        storage.save_ledger(initial)
        original_contents = self.data_file.read_bytes()
        updated = {"settings": {"auto_daily_backup": True}, "expenses": [{"id": "new"}]}

        with mock.patch.object(Path, "write_bytes", side_effect=OSError("disk full")):
            with self.assertRaises(storage.LedgerBackupError):
                storage.save_ledger(updated)

        self.assertEqual(self.data_file.read_bytes(), original_contents)

    def test_daily_backup_creates_missing_backup_directory(self):
        initial = {"settings": {"auto_daily_backup": False}, "expenses": []}
        storage.save_ledger(initial)
        original_contents = self.data_file.read_bytes()
        self.backups_dir.rmdir()
        updated = {"settings": {"auto_daily_backup": True}, "expenses": [{"id": "new"}]}

        storage.save_ledger(updated)

        backup_name = f"defterdar_{datetime.now().strftime('%Y-%m-%d')}.json"
        self.assertEqual((self.backups_dir / backup_name).read_bytes(), original_contents)
        self.assertEqual(storage.load_ledger()["expenses"], [{"id": "new"}])

    def test_existing_invalid_daily_backup_aborts_primary_write(self):
        initial = {"settings": {"auto_daily_backup": False}, "expenses": []}
        storage.save_ledger(initial)
        original_contents = self.data_file.read_bytes()
        backup_name = f"defterdar_{datetime.now().strftime('%Y-%m-%d')}.json"
        (self.backups_dir / backup_name).write_text("{broken", encoding="utf-8")
        updated = {"settings": {"auto_daily_backup": True}, "expenses": [{"id": "new"}]}

        with self.assertRaises(storage.LedgerBackupError):
            storage.save_ledger(updated)

        self.assertEqual(self.data_file.read_bytes(), original_contents)


if __name__ == "__main__":
    unittest.main()
