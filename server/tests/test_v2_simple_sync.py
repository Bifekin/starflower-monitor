import http.client
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import threading
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "server"))
spec = importlib.util.spec_from_file_location("farm_server_v2", ROOT / "server/server.py")
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)


class SimpleSyncV2Tests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parent)
        cls.key = "farm8888"
        cls.cfg = {"sync_key": cls.key, "bind": "127.0.0.1", "port": 0}
        cls.store = server.Store(Path(cls.folder.name) / "state")
        cls.http = server.BoundedServer(("127.0.0.1", 0), server.Handler, cls.cfg, cls.store, None)
        cls.thread = threading.Thread(target=cls.http.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.http.shutdown()
        cls.http.server_close()
        cls.folder.cleanup()

    def req(self, path, method="GET", token=None, body=None):
        c = http.client.HTTPConnection("127.0.0.1", self.http.server_port, timeout=5)
        h = {"Content-Type": "application/json"}
        if token is not None:
            h["Authorization"] = "Bearer " + token
        if body is not None and not isinstance(body, (str, bytes)):
            body = json.dumps(body).encode("utf-8")
        try:
            c.request(method, path, body=body, headers=h)
            r = c.getresponse()
            return r.status, r.read()
        finally:
            c.close()

    def test_simple_key_auth_ping_and_reject_wrong(self):
        self.assertEqual(self.req("/api/ping", "POST", self.key, {})[0], 200)
        self.assertEqual(self.req("/api/ping", "POST", "wrongkey", {})[0], 401)
        self.assertEqual(self.req("/api/status", "GET", "wrongkey")[0], 401)

    def test_schema2_full_snapshot_and_restart_persistence(self):
        now = server.now_ms()
        snap = {
            "schema": 2,
            "deviceId": "pad_vivo_air",
            "deviceName": "vivo Pad Air",
            "sentAt": now,
            "monitoring": True,
            "status": "大果监测 · 33 颗",
            "plants": [],
            "fruitV2": [
                {
                    "id": "fw_watermelon",
                    "name": "西瓜",
                    "cardType": "multi",
                    "thresholdKg": 100,
                    "enabled": True,
                    "cardCount": 3,
                    "lastScanAt": now,
                    "fruits": [
                        {"cardIndex": 1, "fruitIndex": 1, "slotLabel": "第1株 · 果1", "state": "growing", "maturity": 50, "weight": 60.5, "estimate": 121.0, "aboveThreshold": True, "observedAt": now},
                        {"cardIndex": 3, "fruitIndex": 1, "slotLabel": "第3株 · 果1", "state": "mature", "maturity": 100, "weight": 88.0, "estimate": 88.0, "aboveThreshold": False, "observedAt": now},
                    ],
                },
                {
                    "id": "fw_umbrella",
                    "name": "星梦伞",
                    "cardType": "single",
                    "thresholdKg": 100,
                    "enabled": True,
                    "cardCount": 1,
                    "lastScanAt": now,
                    "fruits": [
                        {"cardIndex": 1, "fruitIndex": i, "slotLabel": f"果实 #{i}", "state": "mature", "maturity": 100, "weight": 50.0 + i, "estimate": 50.0 + i, "aboveThreshold": False, "observedAt": now}
                        for i in range(1, 14)
                    ],
                },
            ],
            "craft": {
                "enabled": True,
                "toolName": "流星魔杖（流星法杖）",
                "phase": "collect",
                "nextDueAt": now + 3600000,
                "completedRounds": 3,
                "countdown": "流星魔杖 · 11:00 领取",
                "lastStatus": "制作中",
            },
            "queue": {
                "policy": "craft_first",
                "policyLabel": "加工优先",
                "currentTask": "正在执行：大果监测",
                "items": ["① 大果监测 · 5 种植株", "② 自动加工 · 流星魔杖"],
                "recent": ["09:10 ✓ 自动加工 · 流星魔杖"],
            },
        }
        code, body = self.req("/api/snapshot", "POST", self.key, snap)
        self.assertEqual(code, 200, body.decode("utf-8", "ignore"))
        code, body = self.req("/api/status", "GET", self.key)
        self.assertEqual(code, 200)
        view = json.loads(body)
        dev = view["devices"][0]
        self.assertEqual(dev["schema"], 2)
        self.assertEqual(len(dev["fruitV2"][1]["fruits"]), 13)
        self.assertEqual(dev["craft"]["completedRounds"], 3)
        self.assertEqual(dev["queue"]["policy"], "craft_first")

        # Restart persistence
        reloaded = server.Store(self.store.folder)
        self.assertIn("pad_vivo_air", reloaded.devices)
        self.assertEqual(len(reloaded.devices["pad_vivo_air"]["fruitV2"][1]["fruits"]), 13)

    def test_schema2_alerts_large_fruit_and_craft(self):
        # Subscribe first to establish cursor (fresh subscription intentionally skips pre-existing events)
        code, init_body = self.req("/api/alerts?kinds=large_fruit,maturity_node,craft_done,craft_paused", "GET", self.key)
        self.assertEqual(code, 200)
        cursor = json.loads(init_body)["cursor"]

        now = server.now_ms()
        a1 = {"schema": 2, "kind": "large_fruit", "eventId": "ev1", "deviceId": "pad1", "deviceName": "平板", "plantId": "fw_wm", "plantName": "西瓜", "slot": "第1株 · 果3", "weight": 60.5, "maturity": 50, "estimate": 121.0, "threshold": 100.0, "observedAt": now}
        a2 = {"schema": 2, "kind": "craft_done", "eventId": "ev2", "deviceId": "pad1", "deviceName": "平板", "plantId": "craft_workshop", "plantName": "流星魔杖", "slot": "加工工坊", "title": "已领取 · 流星魔杖", "message": "第 1 轮已完成", "observedAt": now}
        a3 = {"schema": 2, "kind": "craft_paused", "eventId": "ev3", "deviceId": "pad1", "deviceName": "平板", "plantId": "craft_workshop", "plantName": "瑞雪喷枪", "slot": "加工工坊", "title": "自动加工已安全暂停", "message": "材料不足", "observedAt": now}
        for ev in (a1, a2, a3):
            code, body = self.req("/api/alerts", "POST", self.key, ev)
            self.assertEqual(code, 200, body.decode("utf-8", "ignore"))
        code, body = self.req(f"/api/alerts?after={cursor}&kinds=large_fruit,maturity_node,craft_done,craft_paused", "GET", self.key)
        self.assertEqual(code, 200)
        got = json.loads(body)
        self.assertEqual(len(got["alerts"]), 3)
        self.assertEqual(got["alerts"][0]["slot"], "第1株 · 果3")
        self.assertEqual(got["alerts"][1]["kind"], "craft_done")
        self.assertEqual(got["alerts"][2]["kind"], "craft_paused")

    def test_simple_sync_key_config_validation(self):
        with tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parent) as folder:
            p = Path(folder) / "c.json"
            p.write_text(json.dumps({"sync_key": "farm8888", "port": 8080}), encoding="utf-8")
            self.assertEqual(server.config(p)["sync_key"], "farm8888")
            p.write_text(json.dumps({"sync_key": "ab"}), encoding="utf-8")
            with self.assertRaises(ValueError):
                server.config(p)


if __name__ == "__main__":
    unittest.main(verbosity=2)
