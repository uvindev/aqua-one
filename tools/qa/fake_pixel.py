#!/usr/bin/env python3
"""A stand-in for the Aqua One Link app on the Pixel (docs/LINK.md v3), for QA on the emulator.
Listens on 127.0.0.1:7014 (the emulator reaches it as 10.0.2.2). After a correct hello it streams fixes along a
straight road at 50 km/h, a 18% battery, a place name and a barometer altitude; answers listen with HEARD and ask
with ANSWER (or a 429 when ANSWER is "429"). With FAKE_TOKEN=1 it also sends a fake bot token. Every line the player sends is appended to the log file
(snap, places and acted included: local QA output, it holds coordinates). Test controls, read each second: <log>.speed holds the km/h to stream
(0 stops the car where it is); <log>.cmd holds JSON lines to send sealed once (write it elsewhere, then mv it into place):
any line, so stat {th, fps} and objs {ts, o} too (a "ts" of -1 is replaced with this fake's monotonic ms, its px clock).
While <log>.objs exists, its one objs line goes at 10 Hz (as Pixel Vision's stream), "ts" -1 restamped each time; remove it and the objs stop.
1.0.0 final (docs/LINK.md): a ping with ts gets pong {ts, px}; every car command with a cid is acked and runs once (the last
64); while <log>.noack exists nothing is acked, so the car's resends show in the log.
Vision Live (docs/LINK.md › Pixel Vision Live): after the car's vlive, each pass (30 a second) goes as a sealed datagram
(K_objs, seq from 1) to the car's 7014 address, port 7017 (on the emulator: 127.0.0.1 through `adb emu redir add udp:7017:7017`),
and the 10 Hz objs stop for that session; a stat with cf, i50, i95, pps once a second. vlive tcp:true adds each pass on 7014
as objv; tcp:false stops that. While <log>.noudp exists no datagram goes (UDP blocked); while <log>.novision exists no pass goes at all. <log>.vobjs, when present, holds
the objects ([[id,k,x,Z,vx,vZ],...], static); otherwise a lead car breathes 14-26 m ahead and a bus comes the other way.
`fake_pixel.py --vector` prints the LINK.md Vision Live datagram (both sides must match it byte for byte).
Run: python3 -I tools/qa/fake_pixel.py <secret-base64url> <log> [heard] [answer]   (needs the cryptography package)"""
import base64, collections, hashlib, hmac, json, math, os, secrets, socket, struct, sys, threading, time
COMMANDS = {"listen", "ask", "look", "msg_read", "msg_reply", "crash_cancel", "media"}
px = lambda: int(time.monotonic() * 1000)  # the fake's elapsedRealtime
cids = collections.OrderedDict()  # across reconnects, as on the Pixel
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
def vdatagram(k_objs, seq, plain):  # seq (8, big-endian) ‖ AES-256-GCM(K_objs, iv = 4 zero bytes ‖ seq, aad = seq)
    h = struct.pack(">Q", seq); return h + AESGCM(k_objs).encrypt(b"\0" * 4 + h, plain, h)
if len(sys.argv) > 1 and sys.argv[1] == "--vector":
    k = hmac.new(b"\xa5" * 32, b"aqua-objs-v1" + b"\0" * 16 + b"\x11" * 16, hashlib.sha256).digest()
    print(k.hex()); print(vdatagram(k, 1, b'{"s":1,"t":123456789000,"o":[[7,"car",-0.25,18.4,0,-2.5]]}').hex()); sys.exit(0)
SECRET = base64.urlsafe_b64decode(sys.argv[1] + "=" * (-len(sys.argv[1]) % 4)); LOG = sys.argv[2]  # the pairing secret (base64url)
HEARD = sys.argv[3] if len(sys.argv) > 3 else "what is the capital of france"
ANSWER = sys.argv[4] if len(sys.argv) > 4 else "Paris, captain."
def log(o):
    with open(LOG, "a") as f: f.write(json.dumps(o) + "\n")
def serve(conn):
    f = conn.makefile("rwb")
    def raw(text): f.write((text + "\n").encode()); f.flush()
    def plain(o): raw(json.dumps(o))
    hello = json.loads(f.readline() or b"{}"); log(hello)
    if hello.get("t") != "hello": plain({"t": "bad"}); conn.close(); return
    nc = bytes.fromhex(hello.get("n", "")); npx = secrets.token_bytes(16)
    proof = lambda role: hmac.new(SECRET, f"{role}:{nc.hex()}:{npx.hex()}".encode(), hashlib.sha256).hexdigest()
    plain({"t": "chal", "n": npx.hex(), "mac": proof("pixel")})
    auth = json.loads(f.readline() or b"{}"); log(auth)
    if auth.get("t") != "auth" or not hmac.compare_digest(auth.get("mac", ""), proof("player")): plain({"t": "bad"}); conn.close(); return
    plain({"t": "ok", "v": 3, "device": "Fake Pixel"})
    k = AESGCM(hmac.new(SECRET, b"aqua-link-v3" + nc + npx, hashlib.sha256).digest())
    ctr = {"out": 0, "in": 0}; lock = threading.Lock()
    def send(o):  # sealed (docs/LINK.md v3): random IV, direction 0x01 + counter as AAD
        with lock:
            ctr["out"] += 1; iv = os.urandom(12)
            raw(base64.b64encode(iv + k.encrypt(iv, json.dumps(o).encode(), b"\x01" + struct.pack(">Q", ctr["out"]))).decode())
    def recv(line):
        ctr["in"] += 1; b = base64.b64decode(line)
        return json.loads(k.decrypt(b[:12], b[12:], b"\x02" + struct.pack(">Q", ctr["in"])))
    send({"t": "bat", "pct": 18, "chg": False}); send({"t": "place", "name": "Wellawatte"})
    if os.environ.get("FAKE_TOKEN") == "1": send({"t": "token", "bot": "123456789:" + "A" * 35})
    alive = [True]
    vl = {"on": False, "tcp": False}  # the car's vlive
    k_objs = hmac.new(SECRET, b"aqua-objs-v1" + nc + npx, hashlib.sha256).digest()
    to = (conn.getpeername()[0], 7017)
    def vision():
        u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); seq = 0; stat_at = 0; t0 = time.monotonic()
        while alive[0]:
            time.sleep(1 / 30)
            if not vl["on"] or os.path.exists(LOG + ".novision"): continue
            seq += 1; t = time.monotonic() - t0
            try: o = json.loads(open(LOG + ".vobjs").read())
            except (OSError, ValueError):
                zc = 20 + 6 * math.sin(t / 3); oz = 120 - (t * 25) % 130  # a lead car breathing in our lane; a bus oncoming at 25 m/s
                o = [[7, "car", -0.2, round(zc, 2), 0, round(2 * math.cos(t / 3), 2)], [12, "bus", 10.5, round(oz, 2), 0, -25.0], [3, "person", 6.2, 9.0, 0, 0]]
            p = {"s": seq, "t": time.monotonic_ns(), "o": o}
            try:
                if not os.path.exists(LOG + ".noudp"): u.sendto(vdatagram(k_objs, seq, json.dumps(p, separators=(",", ":")).encode()), to)
                if vl["tcp"]: send({"t": "objv", "p": p})
                if time.monotonic() - stat_at >= 1: stat_at = time.monotonic(); send({"t": "stat", "th": 0, "fps": 30.0, "cf": 30.0, "i50": 14.0, "i95": 22.0, "pps": 30.0})
            except OSError: return
    threading.Thread(target=vision, daemon=True).start()
    def stream():
        la = 6.8406
        while alive[0]:
            try: kmh = float(open(LOG + ".speed").read())
            except (OSError, ValueError): kmh = 50
            la += kmh / 3.6 / 111195
            try: acc = float(open(LOG + ".acc").read())  # <log>.acc: the fixes' accuracy in m (default 4; over 50 the car rejects them)
            except (OSError, ValueError): acc = 4
            try:
                send({"t": "fix", "lat": la, "lon": 79.8712, "acc": acc, "spd": kmh / 3.6, "brg": 0, "alt": 9, "ts": int(time.time() * 1000)})
                send({"t": "baro", "alt": 14.2})
                try: os.replace(LOG + ".cmd", LOG + ".cmd.taken")  # taken once: a command never repeats
                except OSError: pass
                else:
                    for line in open(LOG + ".cmd.taken"):
                        if line.strip():
                            o = json.loads(line)
                            if o.get("ts") == -1: o["ts"] = px()
                            send(o)
            except OSError: return
            time.sleep(1)
    threading.Thread(target=stream, daemon=True).start()
    def objs():
        while alive[0]:
            try: o = json.loads(open(LOG + ".objs").read())
            except (OSError, ValueError): o = None
            if o is not None and not vl["on"]:  # Vision Live stops the 15 Hz objs for this session
                if o.get("ts") == -1: o["ts"] = px()
                try: send(o)
                except OSError: return
            time.sleep(0.1)
    threading.Thread(target=objs, daemon=True).start()
    try:
        for line in f:
            o = recv(line.strip()); log(o)
            if o.get("t") in COMMANDS and o.get("cid"):
                if os.path.exists(LOG + ".noack"): continue
                send({"t": "ack", "cid": o["cid"]})
                if o["cid"] in cids: continue  # a resend: acked again, never run again
                cids[o["cid"]] = 1
                while len(cids) > 64: cids.popitem(last=False)
            if o.get("t") == "vlive": vl["on"] = True; vl["tcp"] = bool(o.get("tcp"))
            if o.get("t") == "ping": send({"t": "pong", "ts": o["ts"], "px": px()} if "ts" in o else {"t": "pong"})
            if o.get("t") == "listen":  # <log>.heard, when present, replaces the command-line phrase (one session, many phrases)
                try: said = open(LOG + ".heard").read().strip()
                except OSError: said = HEARD
                send({"t": "heard", "text": said})
            if o.get("t") == "ask":
                send({"t": "answer", "id": o.get("id"), "text": None, "err": "429"} if ANSWER == "429" else {"t": "answer", "id": o.get("id"), "text": ANSWER, "err": None})
    finally: alive[0] = False
s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(("127.0.0.1", 7014)); s.listen(2)
while True:
    c, _ = s.accept(); threading.Thread(target=serve, args=(c,), daemon=True).start()
