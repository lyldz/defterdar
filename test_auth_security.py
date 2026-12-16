import hashlib
import shutil
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient

import app as defterdar_app
import storage


class PinAuthenticationSecurityTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_auth_test_"))
        self.data_file = self.tmp_dir / "defterdar.json"
        self.backups_dir = self.tmp_dir / "backups"
        self.closings_dir = self.tmp_dir / "closings"
        self.uploads_dir = self.tmp_dir / "uploads"
        for directory in (self.backups_dir, self.closings_dir, self.uploads_dir):
            directory.mkdir(parents=True, exist_ok=True)
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.data_file),
            patch.object(storage, "BACKUPS_DIR", self.backups_dir),
            patch.object(storage, "CLOSINGS_DIR", self.closings_dir),
            patch.object(storage, "UPLOADS_DIR", self.uploads_dir),
            patch.object(defterdar_app, "DATA_FILE", self.data_file),
            patch.object(defterdar_app, "CLOSINGS_DIR", self.closings_dir),
            patch.object(defterdar_app, "UPLOADS_DIR", self.uploads_dir),
            patch.object(defterdar_app, "PIN_LOGIN_MAX_ATTEMPTS", 3),
            patch.object(defterdar_app, "PIN_LOGIN_LOCKOUT_SECONDS", 1),
        ]
        for patcher in self.patchers:
            patcher.start()
        with defterdar_app._LOGIN_FAILURES_LOCK:
            defterdar_app._LOGIN_FAILURES.clear()
        defterdar_app.ACTIVE_SESSIONS.clear()
        storage.load_ledger()
        self.client = TestClient(defterdar_app.app)

    def tearDown(self):
        self.client.close()
        with defterdar_app._LOGIN_FAILURES_LOCK:
            defterdar_app._LOGIN_FAILURES.clear()
        defterdar_app.ACTIVE_SESSIONS.clear()
        for patcher in reversed(self.patchers):
            patcher.stop()
        shutil.rmtree(self.tmp_dir, ignore_errors=True)

    def test_hashes_use_distinct_random_salts(self):
        first_hash = storage.hash_pin("1234")
        second_hash = storage.hash_pin("1234")

        self.assertNotEqual(first_hash, second_hash)
        self.assertTrue(first_hash.startswith("scrypt$1$"))
        self.assertTrue(storage.verify_pin("1234", first_hash))
        self.assertFalse(storage.verify_pin("4321", first_hash))

    def test_legacy_hash_migrates_only_after_successful_login(self):
        ledger = storage.load_ledger()
        user = next(user for user in ledger["settings"]["users"] if user["id"] == "user_1")
        legacy_hash = hashlib.sha256(b"defterdar_v2_0000").hexdigest()
        user["pin_hash"] = legacy_hash
        storage.save_ledger(ledger)

        failed = self.client.post("/api/auth/login", json={"pin": "9999", "user_id": "user_1"})
        self.assertEqual(failed.status_code, 401)
        self.assertEqual(
            next(user for user in storage.load_ledger()["settings"]["users"]
                 if user["id"] == "user_1")["pin_hash"],
            legacy_hash,
        )

        success = self.client.post("/api/auth/login", json={"pin": "0000", "user_id": "user_1"})
        self.assertEqual(success.status_code, 200)
        upgraded_hash = next(
            user for user in storage.load_ledger()["settings"]["users"]
            if user["id"] == "user_1"
        )["pin_hash"]
        self.assertNotEqual(upgraded_hash, legacy_hash)
        self.assertTrue(storage.verify_pin("0000", upgraded_hash))

    def test_repeated_failures_return_retry_after_and_unlock(self):
        for _ in range(2):
            response = self.client.post(
                "/api/auth/login", json={"pin": "9999", "user_id": "user_1"}
            )
            self.assertEqual(response.status_code, 401)

        locked = self.client.post(
            "/api/auth/login", json={"pin": "9999", "user_id": "user_1"}
        )
        self.assertEqual(locked.status_code, 429)
        self.assertGreaterEqual(int(locked.headers["Retry-After"]), 1)

        time.sleep(1.05)
        success = self.client.post(
            "/api/auth/login", json={"pin": "0000", "user_id": "user_1"}
        )
        self.assertEqual(success.status_code, 200)

    def test_account_lockout_applies_across_client_ips(self):
        for _ in range(3):
            response = self.client.post(
                "/api/auth/login", json={"pin": "9999", "user_id": "user_1"}
            )
        self.assertEqual(response.status_code, 429)

        other_ip_client = TestClient(defterdar_app.app, client=("192.0.2.10", 50000))
        try:
            response = other_ip_client.post(
                "/api/auth/login", json={"pin": "0000"}
            )
            self.assertEqual(response.status_code, 429)
            self.assertGreaterEqual(int(response.headers["Retry-After"]), 1)
        finally:
            other_ip_client.close()
