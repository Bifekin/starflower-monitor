"""Bounded farm relay and SQLite harvest history. Python standard library only.

Supports BOTH:
  1. Simple single-key mode (recommended):
     python server.py --port 8080 --key myfarm888
     (or config JSON with {"sync_key": "myfarm888", "bind": "0.0.0.0", "port": 8080, "state_dir": "./state"})
     One memorable 4~64 char sync key shared by tablet uploader & phone/web viewer, works on HTTP LAN or HTTPS.
  2. Legacy dual-token HTTPS mode (100% backward compatible):
     {"public_host": "...", "read_token": "...", "write_token": "..."}
"""
import argparse
import hmac
import http.server
import json
import math
import os
from pathlib import Path
import re
import secrets
import signal
import socket
import ssl
import sqlite3
import tempfile
import threading
import time
from urllib.parse import urlsplit, parse_qs, quote
from harvest_store import HistoryStore, Conflict

ROOT = Path(__file__).resolve().parent
MAX_BODY = 128 * 1024
ID = re.compile(r"[A-Za-z0-9_-]{1,64}\Z")
SYNC_KEY = re.compile(r"[A-Za-z0-9_-]{4,64}\Z")
STATES = {"unknown", "growing", "mature", "empty", "unread", "kept", "updated"}
ALERT_TTL = 15 * 60 * 1000
MAX_ALERTS = 256
ALERT_KINDS = {"large_fruit", "maturity_node", "craft_done", "craft_paused"}


def now_ms():
    return int(time.time() * 1000)


def number(value, maximum=None):
    if value is None:
        return None
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value) or value < 0 or (maximum is not None and value > maximum):
        raise ValueError("invalid number")
    return value


def text(value, limit):
    if not isinstance(value, str) or len(value) > limit or any(ord(c) < 32 for c in value):
        raise ValueError("invalid text")
    return value


def identifier(value):
    if not isinstance(value, str) or not ID.fullmatch(value):
        raise ValueError("invalid identifier")
    return value


def timestamp(value):
    if isinstance(value, bool) or not isinstance(value, int) or not 0 <= value <= now_ms() + 300000:
        raise ValueError("invalid timestamp")
    return value


def _sanitize_legacy_plants(plants):
    if not isinstance(plants, list) or len(plants) > 32:
        raise ValueError("invalid plants")
    out, seen = [], set()
    for plant in plants:
        plant_id = identifier(plant.get("id"))
        count = plant.get("capacity")
        if plant_id in seen or isinstance(count, bool) or not isinstance(count, int) or not 1 <= count <= 4:
            raise ValueError("invalid plant")
        seen.add(plant_id)
        item = {"id": plant_id, "name": text(plant.get("name"), 30), "capacity": count,
                "enabled": plant.get("enabled") is True,
                "mode": "node" if plant.get("mode") == "node" else "weight", "fruits": []}
        fruits = plant.get("fruits")
        if not isinstance(fruits, list) or len(fruits) != count:
            raise ValueError("invalid fruits")
        for index, fruit in enumerate(fruits):
            state = fruit.get("state", "unknown")
            if fruit.get("slot") != chr(65 + index) or state not in STATES:
                raise ValueError("invalid fruit")
            item["fruits"].append({"slot": chr(65 + index), "selected": fruit.get("selected") is True,
                "state": state, "maturity": number(fruit.get("maturity"), 100),
                "weight": number(fruit.get("weight"), 1e9), "estimate": number(fruit.get("estimate"), 1e12),
                "observedAt": timestamp(fruit.get("observedAt", 0))})
        out.append(item)
    return out


def _sanitize_fruit_v2(raw_list):
    if raw_list is None:
        return []
    if not isinstance(raw_list, list) or len(raw_list) > 64:
        raise ValueError("invalid fruitV2")
    out, seen = [], set()
    for plant in raw_list:
        if not isinstance(plant, dict):
            raise ValueError("invalid fruitV2 item")
        pid = identifier(plant.get("id"))
        if pid in seen:
            raise ValueError("duplicate fruitV2 id")
        seen.add(pid)
        card_type = "single" if plant.get("cardType") == "single" else "multi"
        card_count = plant.get("cardCount", 0)
        if isinstance(card_count, bool) or not isinstance(card_count, int) or not 0 <= card_count <= 200:
            raise ValueError("invalid cardCount")
        fruits_raw = plant.get("fruits", [])
        if not isinstance(fruits_raw, list) or len(fruits_raw) > 128:
            raise ValueError("invalid fruitV2 fruits")
        fruits = []
        for f in fruits_raw:
            if not isinstance(f, dict):
                raise ValueError("invalid fruitV2 entry")
            st = f.get("state", "unknown")
            if st not in STATES:
                raise ValueError("invalid fruitV2 state")
            ci = f.get("cardIndex", 1)
            fi = f.get("fruitIndex", 1)
            if isinstance(ci, bool) or not isinstance(ci, int) or not 1 <= ci <= 200:
                raise ValueError("invalid cardIndex")
            if isinstance(fi, bool) or not isinstance(fi, int) or not 1 <= fi <= 200:
                raise ValueError("invalid fruitIndex")
            fruits.append({
                "cardIndex": ci,
                "fruitIndex": fi,
                "slotLabel": text(f.get("slotLabel", f"#{fi}"), 24),
                "state": st,
                "maturity": number(f.get("maturity"), 100),
                "weight": number(f.get("weight"), 1e9),
                "estimate": number(f.get("estimate"), 1e12),
                "aboveThreshold": f.get("aboveThreshold") is True,
                "observedAt": timestamp(f.get("observedAt", 0)),
            })
        out.append({
            "id": pid,
            "name": text(plant.get("name"), 30),
            "cardType": card_type,
            "thresholdKg": number(plant.get("thresholdKg", 100), 1e9),
            "enabled": plant.get("enabled") is True,
            "cardCount": card_count,
            "lastScanAt": timestamp(plant.get("lastScanAt", 0)),
            "fruits": fruits,
        })
    return out


def _sanitize_craft(raw):
    if raw is None:
        return None
    if not isinstance(raw, dict):
        raise ValueError("invalid craft")
    rounds = raw.get("completedRounds", 0)
    if isinstance(rounds, bool) or not isinstance(rounds, int) or not 0 <= rounds <= 1000000:
        raise ValueError("invalid rounds")
    next_due = raw.get("nextDueAt", 0)
    if isinstance(next_due, bool) or not isinstance(next_due, int) or not 0 <= next_due <= now_ms() + 7 * 86400 * 1000:
        raise ValueError("invalid nextDueAt")
    return {
        "enabled": raw.get("enabled") is True,
        "toolName": text(raw.get("toolName", ""), 60),
        "phase": "collect" if raw.get("phase") == "collect" else "craft",
        "nextDueAt": next_due,
        "completedRounds": rounds,
        "countdown": text(raw.get("countdown", ""), 120),
        "lastStatus": text(raw.get("lastStatus", ""), 180),
    }


def _sanitize_queue(raw):
    if raw is None:
        return None
    if not isinstance(raw, dict):
        raise ValueError("invalid queue")
    items = raw.get("items", [])
    recent = raw.get("recent", [])
    if not isinstance(items, list) or len(items) > 16 or not isinstance(recent, list) or len(recent) > 16:
        raise ValueError("invalid queue list")
    return {
        "policy": text(raw.get("policy", "craft_first"), 24),
        "policyLabel": text(raw.get("policyLabel", "加工优先"), 30),
        "currentTask": text(raw.get("currentTask", "待命"), 120),
        "items": [text(str(x), 140) for x in items],
        "recent": [text(str(x), 160) for x in recent],
    }


def snapshot(raw):
    """Whitelist fields so credentials, OCR text, screenshots and logs are never persisted."""
    if not isinstance(raw, dict) or type(raw.get("schema")) is not int or raw.get("schema") not in (1, 2):
        raise ValueError("unsupported schema")
    schema = raw["schema"]
    result = {
        "schema": schema,
        "deviceId": identifier(raw.get("deviceId")),
        "deviceName": text(raw.get("deviceName", "平板"), 60),
        "sentAt": timestamp(raw.get("sentAt")),
        "monitoring": raw.get("monitoring") is True,
        "status": text(raw.get("status", ""), 180),
        "plants": _sanitize_legacy_plants(raw.get("plants", [] if schema == 2 else None)),
    }
    if schema == 2:
        result["fruitV2"] = _sanitize_fruit_v2(raw.get("fruitV2", []))
        result["craft"] = _sanitize_craft(raw.get("craft"))
        result["queue"] = _sanitize_queue(raw.get("queue"))
    return result


def alert(raw):
    """Explicit weight, maturity-node, and v2 craft/large-fruit events."""
    if not isinstance(raw, dict) or type(raw.get("schema")) is not int or raw["schema"] not in (1, 2) or raw.get("kind") not in ALERT_KINDS:
        raise ValueError("invalid alert")
    schema = raw["schema"]
    kind = raw["kind"]
    if schema == 1 and kind not in ("large_fruit", "maturity_node"):
        raise ValueError("invalid schema1 alert kind")
    result = {"schema": schema, "kind": kind}
    for key in ("eventId", "deviceId", "plantId"):
        result[key] = identifier(raw.get(key))
    for key, limit in (("deviceName", 60), ("plantName", 30)):
        result[key] = text(raw.get(key), limit)
    if schema == 1:
        result["slot"] = raw.get("slot")
        if result["slot"] not in ("A", "B", "C", "D"):
            raise ValueError("invalid slot")
    else:
        result["slot"] = text(raw.get("slot", ""), 24)
        if not result["slot"]:
            raise ValueError("invalid slot")
    if kind in ("craft_done", "craft_paused"):
        result["title"] = text(raw.get("title", ""), 80)
        result["message"] = text(raw.get("message", ""), 200)
        result["observedAt"] = timestamp(raw.get("observedAt"))
        return result
    fields = (("maturity", 100),) if kind == "maturity_node" else (("weight", 1e9), ("estimate", 1e12), ("threshold", 1e12), ("maturity", 100))
    for key, maximum in fields:
        result[key] = number(raw.get(key), maximum)
        if result[key] is None:
            raise ValueError("missing number")
    if kind == "maturity_node":
        p = result["maturity"]
        if not 9 <= p <= 99 or p != int(p) or int(p) % 10 != 9:
            raise ValueError("not a maturity node")
        if "weight" in raw or "estimate" in raw:
            for key, maximum in (("weight", 1e9), ("estimate", 1e12)):
                result[key] = number(raw.get(key), maximum)
                if result[key] is None:
                    raise ValueError("incomplete node weight")
    elif schema == 1 and (result["maturity"] >= 100 or result["estimate"] <= result["threshold"]):
        raise ValueError("not a growing large fruit")
    elif schema == 2 and result["estimate"] < result["threshold"]:
        raise ValueError("below threshold")
    result["observedAt"] = timestamp(raw.get("observedAt"))
    return result


class AlertStore:
    def __init__(self, folder):
        self.folder = Path(folder) / "alerts"
        self.folder.mkdir(exist_ok=True)
        self.path = self.folder / "events.json"
        self.lock = threading.Lock()
        self.epoch, self.sequence, self.events = secrets.token_hex(16), 0, []
        try:
            if self.path.exists():
                raw = json.loads(self.path.read_text(encoding="utf-8"))
                if not re.fullmatch(r"[a-f0-9]{32}", raw["epoch"]) or type(raw["sequence"]) is not int or raw["sequence"] < 0:
                    raise ValueError("invalid alert state")
                self.epoch, self.sequence = raw["epoch"], raw["sequence"]
                for item in raw["events"][-MAX_ALERTS:]:
                    clean = alert(item)
                    clean["receivedAt"] = timestamp(item["receivedAt"])
                    clean["sequence"] = item["sequence"]
                    if type(clean["sequence"]) is not int or not 0 < clean["sequence"] <= self.sequence:
                        raise ValueError("invalid alert sequence")
                    self.events.append(clean)
        except (ValueError, KeyError, TypeError, AttributeError):
            self.epoch, self.sequence, self.events = secrets.token_hex(16), 0, []

    def put(self, clean):
        with self.lock:
            now = now_ms()
            events = [e for e in self.events if now - e["receivedAt"] < ALERT_TTL]
            if any(e["eventId"] == clean["eventId"] and e["deviceId"] == clean["deviceId"] for e in events):
                return False
            if now - clean["observedAt"] >= ALERT_TTL:
                return False
            sequence = self.sequence + 1
            events = (events + [dict(clean, receivedAt=now, sequence=sequence)])[-MAX_ALERTS:]
            value = {"epoch": self.epoch, "sequence": sequence, "events": events}
            fd, name = tempfile.mkstemp(prefix=".pending-", dir=self.folder)
            try:
                with os.fdopen(fd, "w", encoding="utf-8") as stream:
                    json.dump(value, stream, ensure_ascii=False, allow_nan=False)
                    stream.flush()
                    os.fsync(stream.fileno())
                os.replace(name, self.path)
            finally:
                if os.path.exists(name):
                    os.unlink(name)
            self.sequence, self.events = sequence, events
            return True

    def view(self, cursor, kinds=None):
        kinds = {"large_fruit"} if kinds is None else kinds
        if cursor and not re.fullmatch(r"[a-f0-9]{32}:[0-9]{1,18}", cursor):
            raise ValueError("invalid cursor")
        with self.lock:
            now, after, reset = now_ms(), self.sequence, False
            if cursor:
                epoch, number = cursor.split(":")
                if epoch == self.epoch and int(number) <= self.sequence:
                    after = int(number)
                else:
                    reset = True
            return {"serverTime": now, "cursor": self.epoch + ":" + str(self.sequence), "reset": reset, "kinds": sorted(kinds),
                    "alerts": [e for e in self.events if e["kind"] in kinds and e["sequence"] > after and now - e["receivedAt"] < ALERT_TTL and now - e["observedAt"] < ALERT_TTL]}


class Store:
    def __init__(self, folder):
        self.folder = Path(folder)
        self.folder.mkdir(parents=True, exist_ok=True)
        self.history = HistoryStore(self.folder)
        self.lock = threading.Lock()
        self.devices = {}
        self.alerts = AlertStore(self.folder)
        for path in self.folder.glob("*.json"):
            try:
                raw = json.loads(path.read_text(encoding="utf-8"))
                clean = snapshot(raw)
                clean["receivedAt"] = timestamp(raw["receivedAt"])
                if len(self.devices) < 8:
                    self.devices[clean["deviceId"]] = clean
            except (ValueError, KeyError, TypeError, AttributeError, OSError):
                pass

    def put(self, clean):
        with self.lock:
            key = clean["deviceId"]
            previous = self.devices.get(key)
            if previous and clean["sentAt"] <= previous["sentAt"]:
                return False
            if key not in self.devices and len(self.devices) >= 8:
                raise ValueError("device limit")
            entry = dict(clean, receivedAt=now_ms())
            data = json.dumps(entry, ensure_ascii=False, allow_nan=False).encode("utf-8")
            fd, name = tempfile.mkstemp(prefix=".pending-", dir=self.folder)
            try:
                with os.fdopen(fd, "wb") as stream:
                    stream.write(data)
                    stream.flush()
                    os.fsync(stream.fileno())
                os.replace(name, self.folder / (key + ".json"))
            finally:
                if os.path.exists(name):
                    os.unlink(name)
            self.devices[key] = entry
            return True

    def view(self):
        with self.lock:
            now = now_ms()
            return {"serverTime": now, "devices": [dict(item, online=0 <= now - item["receivedAt"] < 180000) for item in self.devices.values()]}


class BoundedServer(http.server.ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 16

    def __init__(self, address, handler, config, store, tls_context=None):
        self.config, self.store, self.tls_context = config, store, tls_context
        self.slots = threading.BoundedSemaphore(8)
        super().__init__(address, handler)

    def process_request(self, request, address):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, address)
        except BaseException:
            self.slots.release()
            raise

    def process_request_thread(self, request, address):
        try:
            request.settimeout(8)
            if self.tls_context:
                request = self.tls_context.wrap_socket(request, server_side=True)
            super().process_request_thread(request, address)
        except (OSError, ssl.SSLError):
            self.shutdown_request(request)
        finally:
            self.slots.release()

    def handle_error(self, request, address):
        pass


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "FarmRelay"
    sys_version = ""

    def log_message(self, *args):
        pass

    def reply(self, status, value, kind="application/json; charset=utf-8"):
        body = value if isinstance(value, bytes) else json.dumps(value, ensure_ascii=False, allow_nan=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        self.wfile.write(body)

    def auth(self, role):
        supplied = self.headers.get("Authorization", "")
        sync_key = self.server.config.get("sync_key")
        if sync_key:
            wanted = "Bearer " + sync_key
            return hmac.compare_digest(supplied.encode("utf-8"), wanted.encode("utf-8"))
        token = self.server.config.get(role + "_token")
        if not token:
            return False
        wanted = "Bearer " + token
        return hmac.compare_digest(supplied.encode("utf-8"), wanted.encode("utf-8"))

    def do_GET(self):
        route = urlsplit(self.path).path
        if route == "/healthz":
            return self.reply(200, {"ok": True})
        if route == "/api/status":
            return self.reply(200, self.server.store.view()) if self.auth("read") else self.reply(401, {"error": "unauthorized"})
        if route == "/api/harvests/changes":
            if not (self.auth("read") or self.auth("write")):
                return self.reply(401, {"error": "unauthorized"})
            try:
                query = parse_qs(urlsplit(self.path).query, keep_blank_values=True, max_num_fields=3)
                if set(query) - {"after", "until", "limit"} or any(len(v) != 1 for v in query.values()):
                    raise ValueError("invalid query")
                until = int(query["until"][0]) if "until" in query else None
                return self.reply(200, self.server.store.history.changes(query.get("after", [""])[0], until, int(query.get("limit", ["200"])[0])))
            except (ValueError, TypeError):
                return self.reply(400, {"error": "invalid history query"})
            except (sqlite3.Error, OSError):
                return self.reply(503, {"error": "history unavailable"})
        if route == "/api/alerts":
            if not self.auth("read"):
                return self.reply(401, {"error": "unauthorized"})
            try:
                query = parse_qs(urlsplit(self.path).query, keep_blank_values=True, max_num_fields=2)
                if set(query) - {"after", "kinds"} or any(len(values) != 1 for values in query.values()):
                    raise ValueError("invalid query")
                requested = query.get("kinds", ["large_fruit"])[0].split(",")
                kinds = set(requested)
                if not kinds or not kinds <= ALERT_KINDS or len(kinds) != len(requested):
                    raise ValueError("invalid kinds")
                return self.reply(200, self.server.store.alerts.view(query.get("after", [""])[0], kinds))
            except ValueError:
                return self.reply(400, {"error": "invalid cursor"})
        files = {"/": ("index.html", "text/html; charset=utf-8"), "/app.js": ("app.js", "text/javascript; charset=utf-8"), "/style.css": ("style.css", "text/css; charset=utf-8")}
        if route in files:
            name, kind = files[route]
            return self.reply(200, (ROOT / "web" / name).read_bytes(), kind)
        self.reply(404, {"error": "not found"})

    def do_POST(self):
        route = urlsplit(self.path).path
        if route not in ("/api/snapshot", "/api/ping", "/api/alerts", "/api/harvests/upload", "/api/harvests/mutate"):
            return self.reply(404, {"error": "not found"})
        if not (self.auth("write") or (route == "/api/harvests/mutate" and self.auth("read"))):
            return self.reply(401, {"error": "unauthorized"})
        try:
            length = int(self.headers.get("Content-Length", "-1"))
            if not 0 <= length <= MAX_BODY or self.headers.get("Transfer-Encoding"):
                return self.reply(413, {"error": "body limit"})
            body = self.rfile.read(length)
            if len(body) != length:
                return self.reply(400, {"error": "incomplete request"})
            if route == "/api/ping":
                return self.reply(200, {"ok": True, "serverTime": now_ms(), "schema": 2})
            if not self.headers.get("Content-Type", "").lower().startswith("application/json"):
                return self.reply(415, {"error": "JSON required"})
            raw = json.loads(body.decode("utf-8"), parse_constant=lambda x: (_ for _ in ()).throw(ValueError("nonfinite")))
            if route == "/api/harvests/upload":
                return self.reply(200, self.server.store.history.upload(raw))
            if route == "/api/harvests/mutate":
                return self.reply(200, self.server.store.history.mutate(raw))
            applied = self.server.store.alerts.put(alert(raw)) if route == "/api/alerts" else self.server.store.put(snapshot(raw))
            self.reply(200, {"ok": True, "applied": applied})
        except Conflict:
            self.reply(409, {"error": "history changed; sync and review again"})
        except (ValueError, TypeError, AttributeError, KeyError, UnicodeError):
            self.reply(400, {"error": "invalid snapshot"})
        except (OSError, sqlite3.Error):
            self.reply(503, {"error": "storage unavailable"})


class ChallengeHandler(Handler):
    def do_GET(self):
        route = urlsplit(self.path).path
        prefix = "/.well-known/acme-challenge/"
        if route.startswith(prefix) and re.fullmatch(r"[A-Za-z0-9_-]{1,256}", route[len(prefix):]):
            path = Path(self.server.config["acme_root"]) / ".well-known/acme-challenge" / route[len(prefix):]
            if path.is_file() and path.stat().st_size <= 4096:
                return self.reply(200, path.read_bytes(), "text/plain")
        self.send_response(308)
        self.send_header("Location", "https://" + self.server.config["public_host"] + "/")
        self.send_header("Content-Length", "0")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True

    def do_POST(self):
        self.reply(426, {"error": "HTTPS required"})


def config(path):
    value = json.loads(Path(path).read_text(encoding="utf-8"))
    if "sync_key" in value:
        key = value.get("sync_key")
        if not isinstance(key, str) or not SYNC_KEY.fullmatch(key):
            raise ValueError("sync_key must be 4~64 chars of A-Za-z0-9_-")
        return value
    if any(not isinstance(value.get(k), str) or not re.fullmatch(r"[A-Za-z0-9_-]{24,256}", value[k]) for k in ("read_token", "write_token")) or value["read_token"] == value["write_token"]:
        raise ValueError("distinct tokens of at least 24 characters required")
    if not re.fullmatch(r"[A-Za-z0-9.-]{1,253}", value.get("public_host", "")):
        raise ValueError("public_host must be an IPv4 address or DNS hostname")
    return value


def _guess_lan_ip():
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except OSError:
        return "127.0.0.1"


def main():
    parser = argparse.ArgumentParser(description="Miracle Farm Toolbox sync relay (HTTP simple mode or HTTPS)")
    parser.add_argument("--config", help="Path to JSON config file")
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--init-config", action="store_true")
    parser.add_argument("--key", help="Quick-start simple sync_key (4~64 chars, shared by tablet & phone)")
    parser.add_argument("--port", type=int, default=8080, help="Port for quick-start mode (default 8080)")
    parser.add_argument("--bind", default="0.0.0.0", help="Bind address for quick-start mode (default 0.0.0.0)")
    parser.add_argument("--state-dir", default=str(ROOT / "state"), help="Data directory for quick-start mode")
    args = parser.parse_args()

    if args.init_config:
        if not args.config:
            parser.error("--init-config requires --config")
        value = {"public_host": "CHANGE_TO_PUBLIC_IP", "bind": "0.0.0.0", "port": 443, "http_port": 80,
                 "state_dir": "/var/lib/starflower-sync/state", "acme_root": "/var/lib/starflower-sync/acme",
                 "cert_file": "/var/lib/starflower-sync/tls/fullchain.pem", "key_file": "/var/lib/starflower-sync/tls/privkey.pem",
                 "read_token": secrets.token_urlsafe(32), "write_token": secrets.token_urlsafe(32)}
        fd = os.open(args.config, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as stream:
            json.dump(value, stream, ensure_ascii=False, indent=2)
        print("Configuration created; tokens were not printed.")
        return

    if args.config:
        value = config(args.config)
        if args.check:
            print("Configuration valid")
            return
        host = value.get("bind", "127.0.0.1")
        port = value.get("port", 443 if value.get("cert_file") else 8080)
        ctx = None
        if value.get("cert_file") and value.get("key_file"):
            ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            ctx.minimum_version = ssl.TLSVersion.TLSv1_2
            ctx.load_cert_chain(value["cert_file"], value["key_file"])
        elif host not in ("127.0.0.1", "::1") and not value.get("sync_key") and not value.get("allow_http"):
            raise ValueError("public listeners require TLS unless simple sync_key/allow_http mode is configured")
    else:
        key = args.key or ("farm" + "".join(secrets.choice("23456789") for _ in range(4)))
        if not SYNC_KEY.fullmatch(key):
            raise ValueError("sync_key must be 4~64 chars of A-Za-z0-9_-")
        value = {"sync_key": key, "bind": args.bind, "port": args.port, "state_dir": args.state_dir}
        host, port, ctx = args.bind, args.port, None
        lan_ip = _guess_lan_ip()
        base_url = f"http://{lan_ip}:{port}"
        pair_link = f"farm://sync?url={quote(base_url, safe=':/')}&key={key}"
        print(f"=== 奇迹农场极简同步服务已启动 ===")
        print(f"本机局域网地址: {base_url}")
        print(f"同步口令 (平板与手机共用): {key}")
        print(f"一键配对口令 (复制到平板和手机直接粘贴): {pair_link}", flush=True)

    store = Store(value["state_dir"])
    server = BoundedServer((host, port), Handler, value, store, ctx)
    if ctx and value.get("http_port"):
        challenge = BoundedServer((host, value["http_port"]), ChallengeHandler, value, store)
        threading.Thread(target=challenge.serve_forever, daemon=True).start()
    if hasattr(signal, "SIGHUP") and ctx:
        signal.signal(signal.SIGHUP, lambda *unused: ctx.load_cert_chain(value["cert_file"], value["key_file"]))
    print("Farm relay ready", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
