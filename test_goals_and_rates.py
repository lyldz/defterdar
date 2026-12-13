import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import app as defterdar_app
import storage


class TestGoalsAndLiveRates(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_goals_test_"))
        self.tmp_data = self.tmp_dir / "defterdar.json"
        self.patchers = [
            patch.object(storage, "DATA_FILE", self.tmp_data),
            patch.object(storage, "BACKUPS_DIR", self.tmp_dir / "backups"),
            patch.object(storage, "CLOSINGS_DIR", self.tmp_dir / "closings"),
        ]
        for p in self.patchers:
            p.start()

    def tearDown(self):
        for p in self.patchers:
            p.stop()

    def test_goals_crud_flow(self):
        created = defterdar_app.create_goal(
            defterdar_app.GoalCreate(title="Acil Fon", target_amount=50000.0, current_amount=10000.0),
            user_id="user_1",
        )
        gid = created["goal"]["id"]
        self.assertEqual(created["goal"]["current_amount"], 10000.0)

        updated = defterdar_app.update_goal(
            gid,
            defterdar_app.GoalUpdate(add_amount=2500.0),
            user_id="user_1",
        )
        self.assertEqual(updated["goal"]["current_amount"], 12500.0)

        defterdar_app.delete_goal(gid, user_id="user_1")
        ledger = storage.load_ledger()
        self.assertEqual(len(ledger.get("goals", [])), 0)

    def test_live_gold_prices_endpoint(self):
        mock_rates = {
            "gram_24": 6200.0,
            "gram_22": 5679.2,
            "ceyrek": 10106.0,
            "yarim": 20212.0,
            "tam": 40424.0,
            "cumhuriyet": 41416.0,
            "usd": 51.2,
            "eur": 55.8,
            "source": "live",
        }
        with patch.object(defterdar_app, "_fetch_live_rates_from_web", return_value=mock_rates):
            res = defterdar_app.get_live_gold_prices(user_id="user_1")
        self.assertEqual(res["gram_24"], 6200.0)
        self.assertEqual(res["source"], "live")


if __name__ == "__main__":
    unittest.main()
