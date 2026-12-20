#!/usr/bin/env python3
"""A stand-in for the Aqua One Link app on the Pixel (docs/LINK.md v1), for QA on the emulator.
Listens on 127.0.0.1:7014 (the emulator reaches it as 10.0.2.2). After a correct hello it streams fixes along a
straight road at 50 km/h, a 18% battery, a place name and a barometer altitude; answers listen with HEARD and ask
with ANSWER (or a 429 when ANSWER is "429"). Every line the player sends is appended to the log file.
Run: python3 -I tools/qa/fake_pixel.py <code> <log> [heard] [answer]"""
import hashlib, hmac, json, secrets, socket, sys, threading, time
KEY_CODE, LOG = sys.argv[1], sys.argv[2]  # the code the fake Pixel was paired with
HEARD = sys.argv[3] if len(sys.argv) > 3 else "what is the capital of france"
ANSWER = sys.argv[4] if len(sys.argv) > 4 else "Paris, captain."
def log(o):
    with open(LOG, "a") as f: f.write(json.dumps(o) + "\n")
def serve(conn):
    f = conn.makefile("rwb")
    def send(o): f.write((json.dumps(o) + "\n").encode()); f.flush()
    hello = json.loads(f.readline() or b"{}"); log(hello)
    if hello.get("t") != "hello": send({"t": "bad"}); conn.close(); return
    n1 = hello.get("n", ""); n2 = secrets.token_hex(16)
    mac = lambda role: hmac.new(KEY_CODE.encode(), f"{role}:{n1}:{n2}".encode(), hashlib.sha256).hexdigest()
    send({"t": "chal", "n": n2, "mac": mac("pixel")})
    auth = json.loads(f.readline() or b"{}"); log(auth)
    if auth.get("t") != "auth" or not hmac.compare_digest(auth.get("mac", ""), mac("player")): send({"t": "bad"}); conn.close(); return
    send({"t": "ok", "v": 2, "device": "Fake Pixel"})
    send({"t": "bat", "pct": 18, "chg": False}); send({"t": "place", "name": "Wellawatte"}); send({"t": "token", "bot": "123456789:" + "A" * 35})
    alive = [True]
    def stream():
        la = 6.8406
        while alive[0]:
            la += 50 / 3.6 / 111195
            try:
                send({"t": "fix", "lat": la, "lon": 79.8712, "acc": 4, "spd": 50 / 3.6, "brg": 0, "alt": 9, "ts": int(time.time() * 1000)})
                send({"t": "baro", "alt": 14.2})
            except OSError: return
            time.sleep(1)
    threading.Thread(target=stream, daemon=True).start()
    try:
        for line in f:
            o = json.loads(line); log(o)
            if o.get("t") == "ping": send({"t": "pong"})
            if o.get("t") == "listen": send({"t": "heard", "text": HEARD})
            if o.get("t") == "ask":
                send({"t": "answer", "id": o.get("id"), "text": None, "err": "429"} if ANSWER == "429" else {"t": "answer", "id": o.get("id"), "text": ANSWER, "err": None})
    finally: alive[0] = False
s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(("127.0.0.1", 7014)); s.listen(2)
while True:
    c, _ = s.accept(); threading.Thread(target=serve, args=(c,), daemon=True).start()
