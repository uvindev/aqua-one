#!/usr/bin/env python3
"""Local stand-in for the Telegram Bot API, for testing the player's Telegram link on the emulator.
Bot API subset: getMe, getUpdates, sendMessage. Control: POST /push (JSON message) queues an update,
GET /sent lists what the car sent. Run: python3 tools/qa/fake_telegram.py 8081"""
import json, sys, urllib.parse
from http.server import BaseHTTPRequestHandler, HTTPServer

updates, sent, next_id = [], [], [1]

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def reply(self, obj):
        b = json.dumps(obj).encode(); self.send_response(200)
        self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b)))
        self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        if self.path == "/sent": return self.reply(sent)
        self.reply({"ok": False})
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode()
        if self.path == "/push":
            updates.append({"update_id": next_id[0], "message": json.loads(body)}); next_id[0] += 1
            return self.reply({"ok": True})
        method = self.path.rsplit("/", 1)[-1]
        f = {k: v[0] for k, v in urllib.parse.parse_qs(body).items()}
        if method == "getMe": return self.reply({"ok": True, "result": {"username": "aqua_test_bot"}})
        if method == "getUpdates":
            off = int(f.get("offset", 0))
            return self.reply({"ok": True, "result": [u for u in updates if u["update_id"] >= off]})
        if method == "sendMessage":
            sent.append(f.get("text", "")); return self.reply({"ok": True, "result": {}})
        self.reply({"ok": False})

HTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 8081), H).serve_forever()
