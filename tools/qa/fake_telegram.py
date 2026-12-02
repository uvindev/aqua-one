#!/usr/bin/env python3
"""Local stand-in for the Telegram Bot API, for testing the player's Telegram link on the emulator.
Bot API subset: getMe, getUpdates, sendMessage, setChatMenuButton.
Control:
  POST /push  queues an update; the body is the Message JSON. A Mini App action is a message with
              "web_app_data": {"data": "{\"a\":\"spin\"}", "button_text": "Open Aqua One"} and no text.
  GET  /sent  what the car sent: [{"text", "reply_markup"}], reply_markup parsed or null.
  GET  /menu  each setChatMenuButton call: [{"at" (unix seconds), "chat_id", "menu_button"}].
  GET  /calls every Bot API call in order: [{"m": method, "p": params}] (HQ: threads, pins, edits, live locations).
  POST /forget/<message_id>  makes that message "deleted", so editMessageText answers 400 "message to edit not found".
  POST /pushupdate  queues a raw update body (e.g. {"callback_query": {...}}); update_id is added.
  POST /failthread/<thread_id>  sendMessage to that topic answers 400 "message thread not found" (a deleted topic).
  POST /notadmin  getChatMember answers that the bot is a plain member (default: admin that can pin).
  GET  /polls  the timeout of each getUpdates call, in order. getUpdates with timeout > 0 long-polls like Telegram:
              it waits up to that many seconds for an update.
Run: python3 tools/qa/fake_telegram.py 8081"""
import json, sys, time, urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

updates, sent, menu, next_id = [], [], [], [1]
calls, msg_ids, next_msg, dead_threads = [], set(), [100], set()
admin = [True]
polls = []

class H(BaseHTTPRequestHandler):
    def log_message(self, format, *args): pass  # noqa: A002 (base class name)
    def reply(self, obj, status=200):
        b = json.dumps(obj).encode(); self.send_response(status)
        self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b)))
        self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        if self.path == "/sent": return self.reply(sent)
        if self.path == "/menu": return self.reply(menu)
        if self.path == "/calls": return self.reply(calls)
        if self.path == "/polls": return self.reply(polls)
        self.reply({"ok": False})
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode()
        if self.path == "/push":
            updates.append({"update_id": next_id[0], "message": json.loads(body)}); next_id[0] += 1
            return self.reply({"ok": True})
        if self.path == "/pushupdate":
            u = json.loads(body); u["update_id"] = next_id[0]; next_id[0] += 1; updates.append(u)
            return self.reply({"ok": True})
        if self.path == "/notadmin":
            admin[0] = False; return self.reply({"ok": True})
        if self.path.startswith("/failthread/"):
            dead_threads.add(self.path.rsplit("/", 1)[-1]); return self.reply({"ok": True})
        if self.path.startswith("/forget/"):
            msg_ids.discard(int(self.path.rsplit("/", 1)[-1])); return self.reply({"ok": True})
        method = self.path.rsplit("/", 1)[-1]
        f = {k: v[0] for k, v in urllib.parse.parse_qs(body).items()}
        if method not in ("getUpdates", "getMe"): calls.append({"m": method, "p": f})
        def new_msg():
            next_msg[0] += 1; msg_ids.add(next_msg[0]); return {"ok": True, "result": {"message_id": next_msg[0]}}
        if method == "sendLocation": return self.reply(new_msg())
        if method == "editMessageText":
            if int(f.get("message_id", 0)) not in msg_ids:
                return self.reply({"ok": False, "error_code": 400, "description": "Bad Request: message to edit not found"}, 400)
            return self.reply({"ok": True, "result": {"message_id": int(f["message_id"])}})
        if method in ("pinChatMessage", "editMessageLiveLocation", "stopMessageLiveLocation"):
            return self.reply({"ok": True, "result": True})
        if method == "getChatMember":
            m = {"status": "administrator", "can_pin_messages": True} if admin[0] else {"status": "member"}
            return self.reply({"ok": True, "result": m})
        if method == "getMe": return self.reply({"ok": True, "result": {"username": "aqua_test_bot"}})
        if method == "getUpdates":
            off = int(f.get("offset", 0)); wait = int(f.get("timeout", 0)); polls.append(wait)
            end = time.time() + wait
            while wait > 0 and time.time() < end and not any(u["update_id"] >= off for u in updates): time.sleep(0.1)
            return self.reply({"ok": True, "result": [u for u in updates if u["update_id"] >= off]})
        if method == "sendMessage" and f.get("message_thread_id") in dead_threads:
            return self.reply({"ok": False, "error_code": 400, "description": "Bad Request: message thread not found"}, 400)
        if method == "answerCallbackQuery": return self.reply({"ok": True, "result": True})
        if method == "sendMessage":
            rm = f.get("reply_markup")
            sent.append({"text": f.get("text", ""), "reply_markup": json.loads(rm) if rm else None})
            return self.reply(new_msg())
        if method == "setChatMenuButton":
            menu.append({"at": round(time.time(), 1), "chat_id": f.get("chat_id"), "menu_button": json.loads(f.get("menu_button", "null"))})
            return self.reply({"ok": True, "result": True})
        self.reply({"ok": False})

ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 8081), H).serve_forever()
