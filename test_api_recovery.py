import json
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from fastapi.testclient import TestClient

import app as defterdar_app
import storage


class RecoveryApiTests(unittest.TestCase):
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
        defterdar_app.ACTIVE_SESSIONS.clear()
        self.client = TestClient(defterdar_app.app)

    def tearDown(self):
        self._backups_patch.stop()
        self._data_patch.stop()
        self._tmp.cleanup()

    def test_corrupt_ledger_returns_recovery_error(self):
        self.data_file.write_text("{broken", encoding="utf-8")

        response = self.client.get("/api/ledger")

        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.json()["detail"]["code"], "ledger_corrupt")
        self.assertEqual(
            response.json()["detail"]["recovery_endpoint"], "/api/recovery/status"
        )

    def test_backup_failure_returns_api_error_without_overwriting_ledger(self):
        ledger = storage.ensure_defaults({})
        ledger["settings"]["lock_enabled"] = False
        storage._atomic_write_json(self.data_file, ledger)
        original_contents = self.data_file.read_bytes()

        with mock.patch.object(Path, "write_bytes", side_effect=OSError("disk full")):
            response = self.client.put(
                "/api/auth/settings", json={"app_name": "Updated"}
            )

        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.json()["detail"]["code"], "ledger_backup_failed")
        self.assertEqual(self.data_file.read_bytes(), original_contents)

    def test_restore_requires_backup_pin_and_preserves_corrupt_file(self):
        backup_name = "defterdar_2026-12-15.json"
        backup = storage.ensure_defaults({})
        backup["settings"]["users"][1]["enabled"] = True
        (self.backups_dir / backup_name).write_text(
            json.dumps(backup), encoding="utf-8"
        )
        self.data_file.write_text("{broken", encoding="utf-8")

        invalid_backup = self.client.post(
            "/api/recovery/restore",
            json={"backup_name": "../outside.json", "pin": "0000"},
        )
        partner_rejected = self.client.post(
            "/api/recovery/restore",
            json={"backup_name": backup_name, "pin": "1111"},
        )
        rejected = self.client.post(
            "/api/recovery/restore",
            json={"backup_name": backup_name, "pin": "wrong"},
        )
        restored = self.client.post(
            "/api/recovery/restore",
            json={"backup_name": backup_name, "pin": "0000"},
        )

        self.assertEqual(invalid_backup.status_code, 400)
        self.assertEqual(
            invalid_backup.json()["detail"]["code"], "invalid_ledger_backup"
        )
        self.assertEqual(partner_rejected.status_code, 401)
        self.assertEqual(rejected.status_code, 401)
        self.assertEqual(restored.status_code, 200)
        archived_name = restored.json()["archived_corrupt_file"]
        self.assertTrue((self.backups_dir / archived_name).exists())
        self.assertEqual(storage.load_ledger()["expenses"], [])


if __name__ == "__main__":
    unittest.main()
