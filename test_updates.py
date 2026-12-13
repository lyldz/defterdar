import hashlib
import io
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest.mock import patch

from fastapi import HTTPException

import app as defterdar_app


class _FakeUrllibResponse(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()
        return False


class TestAppUpdates(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.apk_cache_dir = Path(self._tmp.name) / "apk_cache"
        self._cache_patch = patch.object(defterdar_app, "APK_CACHE_DIR", self.apk_cache_dir)
        self._cache_patch.start()
        with defterdar_app._RELEASE_CACHE_LOCK:
            defterdar_app._RELEASE_CACHE["ts"] = 0.0
            defterdar_app._RELEASE_CACHE["data"] = None

    def tearDown(self):
        self._cache_patch.stop()
        self._tmp.cleanup()

    def test_parse_version_code(self):
        self.assertEqual(defterdar_app._parse_version_code("v101.07"), 10107)
        self.assertEqual(defterdar_app._parse_version_code("101.07"), 10107)
        self.assertEqual(defterdar_app._parse_version_code("v101.7"), 10107)
        self.assertEqual(defterdar_app._parse_version_code("v2.3.4"), 20304)
        self.assertEqual(defterdar_app._parse_version_code("v101.07-rc1"), 10107)
        self.assertEqual(defterdar_app._parse_version_code("invalid"), 0)

    def test_latest_release_picks_highest_apk_version(self):
        mock_releases = [
            {
                "tag_name": "v101.08",
                "draft": True,
                "body": "Draft release",
                "published_at": "2026-12-01T10:00:00Z",
                "assets": [{"name": "defterdar-v101.08.apk", "size": 1000}],
            },
            {
                "tag_name": "v101.06",
                "draft": False,
                "body": "Old release",
                "published_at": "2026-11-28T10:00:00Z",
                "assets": [{"name": "defterdar-v101.06.apk", "size": 2000}],
            },
            {
                "tag_name": "v101.07",
                "draft": False,
                "body": "- Yeni logo\n- Guncelleme bildirimi",
                "published_at": "2026-12-01T12:00:00Z",
                "assets": [{"name": "defterdar-v101.07.apk", "size": 4500000}],
            },
        ]
        with patch.object(defterdar_app, "_fetch_github_json", return_value=mock_releases):
            body = defterdar_app.get_latest_app_release(force=True)
        self.assertEqual(body["tag"], "v101.07")
        self.assertEqual(body["version_name"], "101.07")
        self.assertEqual(body["version_code"], 10107)
        self.assertTrue(body["has_apk"])
        self.assertEqual(body["apk_name"], "defterdar-v101.07.apk")
        self.assertEqual(body["apk_size"], 4500000)
        self.assertEqual(body["download_path"], "/api/app/download-apk/v101.07")

    def test_download_apk_rejects_invalid_tag(self):
        for bad in ("../secret", "bad tag!", "", "a" * 50):
            with self.assertRaises(HTTPException) as ctx:
                defterdar_app.download_release_apk(bad)
            self.assertEqual(ctx.exception.status_code, 400)

    def test_download_apk_streams_bytes(self):
        apk_bytes = b"PK\x03\x04FAKEAPK!"
        expected_sha = hashlib.sha256(apk_bytes).hexdigest()
        mock_rel = {
            "tag_name": "v101.07",
            "assets": [
                {
                    "name": "defterdar-v101.07.apk",
                    "size": len(apk_bytes),
                    "url": "https://api.github.com/repos/lyldz/defterdar/releases/assets/123",
                }
            ],
        }
        with patch.object(defterdar_app, "_fetch_github_json", return_value=mock_rel), patch.object(
            defterdar_app.urllib.request, "urlopen", side_effect=[_FakeUrllibResponse(apk_bytes)]
        ) as m_open:
            resp = defterdar_app.download_release_apk("v101.07")
            self.assertEqual(Path(resp.path).read_bytes(), apk_bytes)
            self.assertEqual(resp.media_type, "application/vnd.android.package-archive")
            self.assertEqual(resp.headers.get("x-apk-sha256"), expected_sha)
            self.assertEqual(m_open.call_count, 1)

            # Second request for same tag & size must be served from cache without hitting GitHub again
            resp2 = defterdar_app.download_release_apk("v101.07")
            self.assertEqual(Path(resp2.path).read_bytes(), apk_bytes)
            self.assertEqual(m_open.call_count, 1)

    def test_read_gh_hosts_token_extracts_oauth_token(self):
        home_dir = Path(self._tmp.name) / "fake_home"
        gh_dir = home_dir / ".config" / "gh"
        gh_dir.mkdir(parents=True, exist_ok=True)
        (gh_dir / "hosts.yml").write_text(
            "github.com:\n    user: lyldz\n    oauth_token: gho_secret_token_123\n",
            encoding="utf-8",
        )
        with patch.dict("os.environ", {"GH_CONFIG_DIR": ""}, clear=False):
            tok = defterdar_app._read_gh_hosts_token(str(home_dir))
        self.assertEqual(tok, "gho_secret_token_123")

    def test_latest_release_without_token_explains_404(self):
        err_404 = urllib.error.HTTPError(
            url="https://api.github.com/repos/lyldz/defterdar/releases?per_page=10",
            code=404,
            msg="Not Found",
            hdrs=None,
            fp=None,
        )
        with patch.object(defterdar_app, "_get_github_token", return_value=None), patch.object(
            defterdar_app, "_fetch_github_json", side_effect=err_404
        ):
            with self.assertRaises(HTTPException) as ctx:
                defterdar_app.get_latest_app_release(force=True)
        self.assertEqual(ctx.exception.status_code, 502)
        self.assertIn("token", ctx.exception.detail.lower())


if __name__ == "__main__":
    unittest.main()
