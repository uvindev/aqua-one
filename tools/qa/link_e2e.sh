#!/usr/bin/env bash
# Aqua One Link end to end on the emulator against tools/qa/fake_pixel.py (docs/LINK.md v3: QR secret, sealed session). Android's own location is off,
# as on the player whose GPS reports nothing. Run: bash tools/qa/link_e2e.sh   (emulator-5600 running, debug APK built)
set -u
R="$(cd "$(dirname "$0")/../.." && pwd)"
export ANDROID_SERIAL=emulator-5600 FAKE_TOKEN=1; A=$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb
L="${TMPDIR:-/tmp}/fake_pixel.log"; SECRET=paWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaU; WRONG=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA
PY=/private/tmp/claude-501/ftv/bin/python  # has the cryptography package
pass=0; fail=0
check() { if eval "$2"; then echo "PASS  $1"; pass=$((pass+1)); else echo "FAIL  $1"; fail=$((fail+1)); fi; }
say() { $A logcat -d -s AquaOne:D | grep 'say:'; } # enqueue time (speak)
played() { $A logcat -d -s AquaOne:I | grep -oE "say \[aqua\]: $1" ; } # play time: what really started speaking
inject() { printf '%s\n' "$1" > "$L.cmd.tmp" && mv "$L.cmd.tmp" "$L.cmd"; } # one sealed line from the fake Pixel, sent within a second
mark() { wc -l < "$L" | tr -d ' '; }
# logq <from line> <python expression>: what the player sent since that line. R all, S snaps, P places, A acted; after(x) = snaps after x.
logq() { "$PY" -I - "$L" "$1" "$2" <<'EOP'
import json, re, sys
R = []
for l in open(sys.argv[1]).read().splitlines()[int(sys.argv[2]):]:
    try: R.append(json.loads(l))
    except ValueError: pass
S = [o["snap"] for o in R if o.get("t") == "snap"]; P = [o["p"] for o in R if o.get("t") == "places"]; A = [o for o in R if o.get("t") == "acted"]
def after(x): return [o["snap"] for o in R[R.index(x) + 1:] if o.get("t") == "snap"]
def first(t): return next((i for i, o in enumerate(R) if o.get("t") == t), 10**9)
D = [o.get("text") for o in R if o.get("t") == "said"]; T = lambda t: [o for o in R if o.get("t") == t]  # 1.0: said texts; lines of a type
C = lambda t: [{k: v for k, v in o.items() if k != "cid"} for o in T(t)]  # 1.0.0 final: lines of a type without their cid
cidok = lambda t: len(T(t)) > 0 and all(re.fullmatch("[0-9a-f]{16}", str(o.get("cid", ""))) for o in T(t))  # each carries a 16-hex cid
# eval: only this script's own literal checks, as check() evals them
try: sys.exit(0 if eval(sys.argv[3]) else 1)
except Exception as e: print("  logq:", type(e).__name__, e); sys.exit(1)
EOP
}
setup() { # code [answer] [extra prefs XML]
  pkill -f fake_pixel.py; sleep 0.5; : > "$L"; rm -f "$L.speed" "$L.cmd" "$L.cmd.taken" "$L.heard" "$L.objs" "$L.noudp" "$L.novision" "$L.vobjs"
  nohup "$PY" -I "$R/tools/qa/fake_pixel.py" "$SECRET" "$L" "what is the capital of france" "${2:-Paris, captain.}" >/dev/null 2>&1 & sleep 1
  $A shell am force-stop com.iamuvin.copilot
  $A shell "run-as com.iamuvin.copilot sh -c 'mkdir -p shared_prefs && cat > shared_prefs/aqua.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="name">Uvin</string><string name="plate">CAC 7014</string><string name="home">6.8406,79.8712</string>
<string name="link_host">10.0.2.2</string><string name="link_secret">$1</string>
<string name="places">{"gym":"6.85123,79.86543"}</string><int name="speed_limit" value="50" />${3:-}</map>
EOF
  $A logcat -c; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null
}
$A uninstall com.iamuvin.copilot >/dev/null 2>&1; $A install "$R/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
for p in ACCESS_FINE_LOCATION RECORD_AUDIO; do $A shell pm grant com.iamuvin.copilot android.permission.$p; done
$A shell cmd location set-location-enabled false
$A emu redir add udp:7017:7017 >/dev/null 2>&1 # Vision Live: the fake Pixel's datagrams reach the emulator (an existing redirection stays)

echo "== Pairing and data"
setup $WRONG; sleep 15
check "a wrong secret: the car drops the impostor, no data flows" "grep -q '\"t\": \"hello\"' '$L' && ! grep -q '\"t\": \"auth\"' '$L' && ! $A logcat -d -s AquaOne:I | grep -q 'from Pixel'"
setup $SECRET; sleep 45 # past the briefing
check "the secret never crosses the network" "! grep -q '$SECRET' '$L' && grep -q '\"t\": \"auth\"' '$L'"
check "speed 47-53 from the Pixel" "$A logcat -d -s AquaOne:I | grep -o 'speed [0-9]* from Pixel' | tail -1 | grep -qE 'speed (4[7-9]|5[0-3]) '"
check "the player pings" "grep -q '\"t\": \"ping\"' '$L'"
check "1.0.0 final: a ping every 2 s, each with ts (car elapsedRealtime)" "logq 0 'len(T(\"ping\")) >= 15 and all(isinstance(o.get(\"ts\"), int) for o in T(\"ping\"))'"
check "car sync: a snap on connect, before the first ping, limit 50 as seeded" "logq 0 'first(\"snap\") < first(\"ping\") and S[0][\"sl\"] == 50'"
check "car sync: the snap carries vo (bool) and ob none" "logq 0 'isinstance(S[0][\"vo\"], bool) and S[0][\"ob\"] == \"none\"'"
check "car sync: places on connect, home first, then gym, valid coordinates" "logq 0 'first(\"places\") < first(\"ping\") and [x[\"n\"] for x in P[0]] == [\"home\", \"gym\"] and P[0][0][\"la\"] == 6.8406 and all(-90 <= x[\"la\"] <= 90 and -180 <= x[\"lo\"] <= 180 for x in P[0])'"
check "low Pixel battery said once" "[ \$(say | grep -c \"Pixel's battery is at 18 percent\") -eq 1 ]"
check "low Pixel battery played once: queued behind the briefing, never dropped by the 8 s chat rule" "[ \$(played 'The Pixel.s battery is at 18 percent\.' | wc -l) -eq 1 ]"
check "link secret wrapped at start: plain gone from prefs and logcat" "P=\$($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml); grep -q 'name=\"link_secret_w\"' <<< \"\$P\" && ! grep -q '$SECRET' <<< \"\$P\" && ! $A logcat -d | grep -q '$SECRET'"
check "bot token from the Pixel stored wrapped (car had none), never plain in prefs or logcat" "P=\$($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml); grep -q 'name=\"tg_token_w\"' <<< \"\$P\" && ! grep -q '123456789:' <<< \"\$P\" && ! $A logcat -d | grep -q '123456789:AAAA'"
inject '{"t":"diag","line":"battery saver on"}'; sleep 3
check "Pixel diag: one line queued for HQ › System, never in logcat" "$A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -q 'Pixel: battery saver on' && ! $A logcat -d | grep -q 'battery saver on'"
$A shell input swipe 600 300 600 300 50 >/dev/null # wake; boarding shows when parked, but we're moving: in flight
$A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; UI=$($A shell cat /sdcard/ui.xml)
check "in-flight screen shows the Pixel speed" "grep -qE 'text=\"(4[7-9]|5[0-3])\"' <<< \"\$UI\""
check "altitude from the Pixel barometer (14 m)" "grep -q 'text=\"14 m\"' <<< \"\$UI\""

echo "== Ask Captain Aqua"
$A shell input tap 937 45; sleep 8 # the voice pill
check "listen sent to the Pixel" "grep -q '\"t\": \"listen\"' '$L'"
check "the question went to Gemini on the Pixel" "grep -q '\"q\": \"what is the capital of france\"' '$L'"
check "the prompt carries no coordinates, plate or name" "! grep '\"t\": \"ask\"' '$L' | sed -E 's/\"cid\": \"[0-9a-f]{16}\"//' | grep -qiE '[0-9]+\\.[0-9]{3,}|CAC|7014|uvin'" # the random cid could hold cac or 7014
check "command ids: listen and ask each carry a 16-hex cid" "logq 0 'cidok(\"listen\") and cidok(\"ask\")'"
check "Captain Aqua speaks the answer" "say | grep -q 'Paris, captain.'"
setup $SECRET 429; sleep 40; $A shell input tap 937 45; sleep 8
check "429: the built-in offline line, no retry" "say | grep -q 'flight computer is busy' && [ \$(grep -c '\"t\": \"ask\"' '$L') -eq 1 ]"
touch "$L.noack"; N=$(mark); $A shell input tap 937 45; sleep 7; rm -f "$L.noack"
check "no ack: listen sent once and resent 3 times with the same cid, none after 5 s" "logq $N 'len(T(\"listen\")) == 4 and len(set(o[\"cid\"] for o in T(\"listen\"))) == 1'"
sleep 6 # the unanswered listen times out at 12 s

echo "== Car sync: controls on the Pixel"
# 1.0: lim is a one-tap act at any speed now; say (typed text) is in the parked set (LINK.md › Acts in two sets).
N=$(mark); inject '{"t":"act","a":"say","q":"hello"}'; sleep 4
check "moving: act say refused with why moving" "logq $N 'len(A) == 1 and A[0] == {\"t\": \"acted\", \"a\": \"say\", \"ok\": False, \"why\": \"moving\"}'"
check "moving: the next snap still has sl 50" "logq $N 'after(A[0])[0][\"sl\"] == 50 and after(A[0])[0][\"s\"] == \"driving\"'"
echo 0 > "$L.speed"; N=$(mark)
for i in $(seq 40); do logq $N 'any(x["s"] == "parked" for x in S)' && break; sleep 1; done; sleep 2
check "parked: the snap goes out at once with s parked" "logq $N 'any(x[\"s\"] == \"parked\" for x in S)'"
N=$(mark); inject '{"t":"act","a":"lim","q":"70"}'; sleep 4
check "parked: act lim 70 acted ok" "logq $N 'len(A) == 1 and A[0][\"ok\"] is True and A[0][\"a\"] == \"lim\" and A[0][\"why\"] == \"Limit set to 70 on the car.\"'"
check "parked: the following snap has sl 70" "logq $N 'after(A[0])[0][\"sl\"] == 70'"
N=$(mark); inject '{"t":"act","a":"lim","q":"120","cid":"00112233445566ff"}'; sleep 2.5; inject '{"t":"act","a":"lim","q":"120","cid":"00112233445566ff"}'; sleep 3
check "act with a cid: acked twice, run once (one acted)" "logq $N 'len([o for o in T(\"ack\") if o.get(\"cid\") == \"00112233445566ff\"]) == 2 and len(A) == 1 and A[0][\"why\"] == \"Limit set to 120 on the car.\"'"
N=$(mark); inject "$("$PY" -I -c 'import json; print(json.dumps({"t": "act", "a": "say", "q": "x\u0007y\u202e" + "z" * 297}))')"; sleep 5
check "say: acted ok" "logq $N 'len(A) == 1 and A[0][\"ok\"] is True and A[0][\"why\"] == \"Said it in the car.\"'"
check "say: spoken cleaned (no control or bidi characters) and cut to 200" "say | grep -o 'Message from the Pixel\\. .*' | tail -1 | '$PY' -I -c 'import sys; t = sys.stdin.read().rstrip(\"\\n\").split(\". \", 1)[1]; sys.exit(0 if t == \"xy\" + \"z\" * 198 else 1)'"
N=$(mark); inject '{"t":"act","a":"fly","q":""}'; sleep 3; inject '{"t":"act"}'; sleep 3
check "unknown or missing action: acted ok false" "logq $N 'len(A) == 2 and A[0][\"a\"] == \"fly\" and A[0][\"ok\"] is False and A[1][\"a\"] == \"\" and A[1][\"ok\"] is False'"
N=$(mark); inject "{\"t\":\"act\",\"a\":\"go\",\"q\":\"$(printf '[%.0s' $(seq 31))\"}"; sleep 4 # 32 brackets: the most a line may carry
check "brackets in free text: the next snap still arrives, d mapped to (, every line 32 brackets or fewer" "logq $N 'len(A) == 1 and A[0][\"ok\"] is True and after(A[0])[0][\"d\"] == \"(\" * 31 and all(sum(json.dumps(o).count(c) for c in \"[{\") <= 32 for o in R)'"
check "snap and places never in logcat" "! $A logcat -d | grep -qE '\"t\":\"(snap|places)\"|6\\.85123'"

echo "== 0.9: road memory, Smooth Landing, Crash Call"
# Potholes seeded north of the start (the fake Pixel drives north at 50 km/h, bearing 0): a confirmed one 1200 m out
# (two hits, two days) and one 1600 m out that Uvin called a speed bump. Only the first may be said.
D=$("$PY" -I -c 'import datetime; print(datetime.date.today().toordinal() - 719163)')
la() { "$PY" -I -c "print(round(6.8406 + $1 / 111195, 6))"; }
P1=$(la 1200); P2=$(la 1600)
HITS="[{\"t\":1,\"la\":$P1,\"lo\":79.8712,\"d\":$((D-2)),\"b\":false},{\"t\":2,\"la\":$P1,\"lo\":79.87125,\"d\":$((D-1)),\"b\":false},{\"t\":3,\"la\":$P2,\"lo\":79.8712,\"d\":$((D-2)),\"b\":false},{\"t\":4,\"la\":$P2,\"lo\":79.8712,\"d\":$((D-1)),\"b\":false},{\"t\":5,\"la\":$P2,\"lo\":79.87122,\"d\":$((D-1)),\"b\":true}]"
# tg_api points at a closed port: the chat makes Telegram "linked" (the report queues) without reaching the real API.
setup $SECRET "" "<string name=\"potholes\">$(sed 's/"/\&quot;/g' <<< "$HITS")</string><long name=\"tg_chat\" value=\"4242\" /><string name=\"tg_api\">http://10.0.2.2:9/bot</string>"
sleep 125
check "tg: the owner chat goes to the Pixel after ok" "logq 0 'any(o.get(\"t\") == \"tg\" and o.get(\"chat\") == 4242 for o in R)'"
check "pothole ahead: said once for the confirmed pothole, never for the speed bump" "[ \$(say | grep -c 'Pothole ahead') -eq 1 ]"
echo 10 > "$L.speed"; sleep 3
inject '{"t":"imu","ev":"bump","g":0.8}'; sleep 2
check "a bump while moving is stored with today's day and counted in the trip" "P=\$($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml); grep -q '&quot;d&quot;:$D,' <<< \"\$P\" && grep -q '&quot;ph&quot;:1' <<< \"\$P\""
echo "that's a bump" > "$L.heard"; $A shell input tap 937 45; sleep 5
check "voice: that's a bump relabels the hit just behind" "P=\$($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml); say | grep -q 'a speed bump. I won.t warn you there' && grep -o '&quot;d&quot;:$D,&quot;b&quot;:true' <<< \"\$P\" | grep -q true"
echo "flood here" > "$L.heard"; $A shell input tap 937 45; sleep 5
check "voice: flood here saves a spot" "P=\$($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml); say | grep -q 'Flood spot saved' && grep -q 'name=\"floods\">\[\[' <<< \"\$P\""
inject '{"t":"stop","score":80}'; sleep 2; inject '{"t":"stop","score":90}'; sleep 2; inject '{"t":"stop","score":101}'; sleep 2
check "stop scores add up in the trip (101 refused)" "$A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -qE '&quot;ls&quot;:170(\.0)?,&quot;ln&quot;:2'"
# The countdown changes every second, so uiautomator never sees an idle screen: read the view's visibility flag from
# dumpsys instead (V visible, G gone), and tap Cancel where the layout puts it (centre of 1280x720, 96 dp tall).
crash_shown() { $A shell dumpsys activity top | grep 'app:id/crash}' | grep -q '{[0-9a-f]* V'; }
echo 0 > "$L.speed"; sleep 3; N=$(mark); inject '{"t":"crash","g":5.2,"kmh":46,"id":1111}'; sleep 3
check "crash: the cockpit countdown shows" "crash_shown"
check "crash: the countdown line is spoken" "say | grep -q 'Possible crash. If you.re all right'"
inject '{"t":"crash_cancel","id":2222}'; sleep 3
check "crash id: a cancel for another countdown leaves this one up" "crash_shown"
$A shell input tap 640 492; sleep 2
check "crash: Cancel hides it and tells the Pixel" "! crash_shown && logq $N 'any(o.get(\"t\") == \"crash_cancel\" for o in R)' && say | grep -q 'Cancelled. Glad you'"
check "crash id: the car's crash_cancel carries the countdown's id" "logq $N 'all(o.get(\"id\") == 1111 for o in T(\"crash_cancel\")) and cidok(\"crash_cancel\")'"
N=$(mark); inject '{"t":"crash","g":4.4,"kmh":30}'; sleep 3
check "crash: a second countdown shows" "crash_shown"
inject '{"t":"crash_cancel"}'; sleep 3
check "crash: cancelled on the Pixel hides it, nothing sent back" "! crash_shown && ! logq $N 'any(o.get(\"t\") == \"crash_cancel\" for o in R)' && say | grep -q 'Crash call cancelled on the Pixel'"
touch "$L.noack"; inject '{"t":"crash","g":4.4,"kmh":30,"ms":3000,"id":3333}'; sleep 2; N=$(mark); $A shell input tap 640 492; sleep 12
check "crash: an unacked car cancel keeps going past the countdown's end, one cid, id 3333" "logq $N 'len(T(\"crash_cancel\")) >= 6 and len(set(o[\"cid\"] for o in T(\"crash_cancel\"))) == 1 and all(o.get(\"id\") == 3333 for o in T(\"crash_cancel\"))'"
rm -f "$L.noack"; sleep 6
$A shell input keyevent KEYCODE_SLEEP; sleep 8; $A shell input keyevent KEYCODE_WAKEUP; sleep 3
check "trip report: Smooth Landing, potholes and rain" "$A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -qE 'Smooth Landing 85 over 2 stops, 1 pothole hit, [0-9]+ min of rain\.'"

echo "== 1.0: remote, talk, messages"
# Acts in two sets (LINK.md 1.0): home, a pinned or saved go, status, brief, lim, talk, mute at any speed; say, yt, welcome parked
# only. Three fresh sessions, because car state leaks: the message chip, the 2 min message gate, a waiting destination.
waitq() { local i; for i in $(seq $(($3 * 2))); do logq "$1" "$2" >/dev/null && return 0; sleep 0.5; done; logq "$1" "$2"; } # <from> <expr> <s>
act() { inject "$("$PY" -I -c 'import json, sys; print(json.dumps({"t": "act", "a": sys.argv[1], "q": sys.argv[2]}))' "$1" "$2")"; } # wait 1.2 s+ before the next (ActGate)
nsay() { say | grep -c "$1"; }
front() { $A shell am force-stop com.google.android.apps.maps; $A shell am force-stop com.google.android.youtube; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null; sleep 1; }
ui() { $A shell input swipe 600 300 600 300 50 >/dev/null; $A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $A shell cat /sdcard/ui.xml; }
setup $SECRET; sleep 40 # moving at 50 km/h, past the briefing
N=$(mark); act mute on; sleep 3
check "mute on: acted ok, the next snap has mu true" "logq $N 'len(A) == 1 and A[0][\"ok\"] is True and after(A[0])[0][\"mu\"] is True'"
C=$(nsay 'say: \[msg\]'); inject '{"t":"msg","id":"0a0a0a0a0a0a","from":"Nimal","app":"WhatsApp"}'; sleep 3; UI=$(ui)
check "muted: a message is not spoken, but the route card shows it" "[ \$(nsay 'say: \\[msg\\]') -eq $C ] && grep -q 'text=\"Message from Nimal. Tap to read.\"' <<< \"\$UI\""
N=$(mark); act mute off; sleep 3
check "mute off: acted ok, the next snap has mu false" "logq $N 'len(A) == 1 and A[0][\"ok\"] is True and after(A[0])[0][\"mu\"] is False'"
N=$(mark); act go "@6.92710,79.86120 Gym Two"; sleep 3
check "moving: go @lat,lng Name acted ok, the next snap has d, dla and dlo" "logq $N 'len(A) == 1 and A[0][\"ok\"] is True and after(A[0])[0][\"d\"] == \"Gym Two\" and abs(after(A[0])[0][\"dla\"] - 6.9271) < 1e-6 and abs(after(A[0])[0][\"dlo\"] - 79.8612) < 1e-6'"
for a in say yt welcome; do
  q=hello; [ $a = yt ] && q=dQw4w9WgXcQ; [ $a = welcome ] && q=Kasun
  N=$(mark); act $a $q; sleep 2.5
  check "moving: $a refused with why moving" "logq $N 'len(A) == 1 and A[0] == {\"t\": \"acted\", \"a\": \"$a\", \"ok\": False, \"why\": \"moving\"}'"
done
N=$(mark); act talk "show me the car"; sleep 4
check "moving: talk show me the car refused aloud (said), no spin" "logq $N 'A[0][\"ok\"] is True and D == [\"That\\x27s available when we\\x27re stopped.\"]' && ! say | grep -q 'Here.s the car'"
echo 0 > "$L.speed"; N=$(mark)
for i in $(seq 40); do logq $N 'any(x["s"] == "parked" for x in S)' && break; sleep 1; done; sleep 2
N=$(mark); act talk "what time is it"; sleep 3
check "parked: talk what time is it, said comes back and the time is spoken" "logq $N 'A[0][\"why\"] == \"Heard.\" and len(D) == 1 and D[0].startswith(\"It\\x27s \")' && say | grep -q \"say: It's \""
N=$(mark); act welcome Kasun; sleep 6
check "parked: welcome acted ok and queued as [welcome], the name never in logcat" "logq $N 'len(A) == 1 and A[0][\"ok\"] is True' && say | grep -q 'say: \[welcome\]' && ! $A logcat -d | grep -q Kasun"
check "welcome: played as a length line, never the text" "$A logcat -d -s AquaOne:I | grep -qE 'say \[welcome\] [0-9]+ chars'"
check "welcome: prefs hold no guests" "! $A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -q guests"
N=$(mark); act yt dQw4w9WgXcQ; sleep 4
check "parked: yt with an id acted ok and a VIEW intent to YouTube started" "logq $N 'A == [{\"t\": \"acted\", \"a\": \"yt\", \"ok\": True, \"why\": \"Playing in the car.\"}]' && $A logcat -d | grep 'START u0' | grep 'android.intent.action.VIEW' | grep -qE 'vnd\.youtube|youtube\.com/watch|pkg=com\.google\.android\.youtube'"
front
N=$(mark); act yt "https://www.youtube.com/watch?v=dQw4w9WgXcQ"; sleep 3
check "parked: yt with a URL refused" "logq $N 'len(A) == 1 and A[0][\"ok\"] is False and A[0][\"why\"] == \"That isn\\x27t a YouTube video id.\"'"

# Part G: every intent in Intents.ALL that is safe on an emulator, talked with its first phrase (an arg intent's prefix + "gym"),
# parked, in a session with no message yet ("read it" must answer, not wait on msg_text). Gemini's answer or the
# no-match line (offline) means the phrase missed its intent.
setup $SECRET; echo 0 > "$L.speed"; sleep 25; inject '{"t":"stat","th":1,"fps":15.0}'; sleep 15
# Part 6: the start's self-test ran 30 s after link up, parked (log lines are plain words, no names).
st() { $A logcat -d -s AquaOne:I | grep -qE "self-test: $1"; }
check "self-test: ran once after the start, parked, with a summary line" "st 'Self-test: [0-9]+ passed' && [ \$($A logcat -d -s AquaOne:I | grep -c 'self-test: Self-test:') -eq 1 ]"
check "self-test: Pixel round trip under 50 ms over 8+ of 10 pings" "st 'pass  Pixel round trip: median [0-9]+ ms over (8|9|10) of 10'"
check "self-test: reconnect after a forced close under 3 s" "st 'pass  Reconnect after a forced close: [0-2]\.[0-9] s'"
check "self-test: Pixel thermal and vision fps from the injected stat" "st 'pass  Pixel thermal 1, vision 15.0 fps'"
check "self-test: H.264 decoder line and Wi-Fi line present" "st '(pass|FAIL)  H.264 hardware decoder' && st '(pass|FAIL)  Wi-Fi'"
SKIP=" settings spin phone_link cinema play pause next previous map map_close save_home hazard flood bump sign reply yes cancel sinhala english not_now "
IL=$("$PY" -I - "$R/app/src/main/java/com/iamuvin/copilot/Intents.kt" <<'EOP'
import re, sys
for l in open(sys.argv[1]):
    m = re.search(r'Intent\("(\w+)", listOf\("([^"]*)"', l)
    if m: print(m.group(1), m.group(2) + ("gym" if "arg = true" in l else ""), sep="|")
EOP
)
n=0
while IFS='|' read -r id ph <&3; do
  case "$SKIP" in *" $id "*) continue;; esac; n=$((n+1))
  N=$(mark); act talk "$ph"
  check "intent $id: talk \"$ph\" gets its own said reply within 8 s" "waitq $N 'len(D) >= 1 and D[0] != \"Paris, captain.\" and not D[0].startswith(\"I didn\\x27t get that\")' 8"
  sleep 1.2; { [ "$id" = home ] || [ "$id" = go ]; } && front
done 3<<< "$IL"
check "intent suite: 20 or more intents parsed from Intents.kt and talked" "[ $n -ge 20 ]"

# Part I, moving (the in-flight screen is still, so uiautomator can read the route card).
setup $SECRET; sleep 40
ID=0123456789ab; C=$(nsay 'say: \[msg\]')
inject "{\"t\":\"msg\",\"id\":\"$ID\",\"from\":\"Kasun\",\"app\":\"WhatsApp\"}"
for i in $(seq 10); do [ "$(nsay 'say: \[msg\]')" -gt $C ] && break; sleep 0.5; done; UI=$(ui)
check "msg: announced within 5 s, the route card shows Message from Kasun" "[ \$(nsay 'say: \\[msg\\]') -eq $((C+1)) ] && grep -q 'text=\"Message from Kasun. Tap to read.\"' <<< \"\$UI\""
N=$(mark); act talk "read it"
check "read it: the car sends msg_read with the id" "waitq $N 'C(\"msg_read\") == [{\"t\": \"msg_read\", \"id\": \"$ID\"}] and cidok(\"msg_read\")' 5"
C=$(nsay 'say: \[msg\]'); inject "{\"t\":\"msg_text\",\"id\":\"$ID\",\"text\":\"on my way home\"}"; sleep 3
check "msg_text: spoken, the text never in logcat" "[ \$(nsay 'say: \\[msg\\]') -eq $((C+1)) ] && ! $A logcat -d | grep -q 'on my way home'"
N=$(mark); act talk "reply see you soon"; sleep 3
check "reply: asks Send 'see you soon' to Kasun?, no msg_reply yet" "logq $N 'D == [\"Send \\x27see you soon\\x27 to Kasun?\"] and T(\"msg_reply\") == []'"
N=$(mark); act talk yes; sleep 3
check "yes: msg_reply with the id and the words" "logq $N 'C(\"msg_reply\") == [{\"t\": \"msg_reply\", \"id\": \"$ID\", \"text\": \"see you soon\"}] and cidok(\"msg_reply\")'"
inject "{\"t\":\"msg_sent\",\"id\":\"$ID\",\"ok\":true}"; sleep 3
check "msg_sent ok: Sent. spoken" "say | grep -q 'say: Sent\.'"
C=$(nsay 'say: \[msg\]'); inject '{"t":"msg","id":"ba9876543210","from":"Kasun","app":"WhatsApp"}'; sleep 3
check "a second message from Kasun within 2 min is not announced" "[ \$(nsay 'say: \\[msg\\]') -eq $C ]"

# Part 2 carry-overs: a test alert says "Test." first (play order, from the play-time log); "hot" once a session.
inject '{"t":"alert","k":"distract","test":true}'; sleep 6
check "alert test:true: Test. plays, then the line" "$A logcat -d -s AquaOne:I | grep -oE 'say \[aqua\]: (Test\.|Eyes on the road\.)' | tail -2 | tr '\n' '|' | grep -qx 'say \[aqua\]: Test\.|say \[aqua\]: Eyes on the road\.|'"
inject '{"t":"alert","k":"hot"}'; sleep 11; inject '{"t":"alert","k":"hot"}'; sleep 4
check "alert hot: The Pixel is hot, vision paused. played once" "[ \$(played 'The Pixel is hot, vision paused\.' | wc -l) -eq 1 ]"

echo "== 1.0.0 final C2: music from the Mini App to the Pixel, focus once per burst"
pkill -f fake_telegram.py; sleep 0.5; nohup python3 -I "$R/tools/qa/fake_telegram.py" 8081 >/dev/null 2>&1 & sleep 1
tg() { curl -s -X POST http://127.0.0.1:8081/push -d "$("$PY" -I -c 'import json, sys, time; print(json.dumps({"message_id": 700, "chat": {"id": 999, "type": "private"}, "from": {"id": 42}, "date": int(time.time()), "web_app_data": {"data": json.dumps({"a": sys.argv[1]}), "button_text": "Open Aqua One"}}))' "$1")" >/dev/null; }
setup $SECRET "" '<string name="tg_api">http://10.0.2.2:8081/bot</string><string name="tg_token">TEST:token</string><long name="tg_chat" value="999" /><long name="tg_user" value="42" />'
echo 0 > "$L.speed"; sleep 40
N=$(mark); tg next
check "Mini App next: one media {cid, a: next} to the Pixel" "waitq $N 'C(\"media\") == [{\"t\": \"media\", \"a\": \"next\"}] and cidok(\"media\")' 25"
check "Mini App next: Telegram answered Sent to the Pixel's music." "for i in \$(seq 20); do curl -s http://127.0.0.1:8081/sent | grep -q 'Sent to the Pixel.s music' && break; sleep 1; done; curl -s http://127.0.0.1:8081/sent | grep -q 'Sent to the Pixel.s music'"
N=$(mark); act play ""; sleep 3
check "Pixel act play: refused as not supported, no media sent" "logq $N 'len(A) == 1 and A[0][\"ok\"] is False and A[0][\"why\"] == \"That action isn\\x27t supported.\" and T(\"media\") == []'"
focus() { $A shell dumpsys audio | sed -n '/Audio Focus stack entries/,/^$/p' | grep -q 'pack: com.iamuvin.copilot'; }
D0=$($A logcat -d -s AquaOne:I | grep -c 'said \[aqua\]'); act say "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen"; sleep 3
check "focus: held while a line plays" "focus"
for i in $(seq 40); do [ "$($A logcat -d -s AquaOne:I | grep -c 'said \[aqua\]')" -gt "$D0" ] && break; sleep 0.5; done; sleep 1.5
check "focus: given up after the last line (400 ms)" "! focus"
pkill -f fake_telegram.py

echo "== 1.0.0 final C3: Pixel Vision objects, Captain Live"
setup $SECRET; sleep 45 # 50 km/h (13.9 m/s), past the briefing
printf '%s\n' '{"t":"objs","ts":-1,"o":[{"id":1,"k":"car","d":8.0,"x":0.3,"v":0.0}]}' > "$L.objs"; sleep 3 # 0.58 s ahead in our lane, 10 Hz
check "Captain Live: a lane car 0.6 s ahead is not called out before 5 s" "[ \$(played 'Keep your distance\.' | wc -l) -eq 0 ]"
sleep 5
check "Captain Live: Keep your distance. played once after 5 s under 1 s behind" "[ \$(played 'Keep your distance\.' | wc -l) -eq 1 ]"
check "Captain Live: no bike or person line for a car" "[ \$(played '(Bike|Person) close by\.' | wc -l) -eq 0 ]"
rm -f "$L.objs"; sleep 2.5; UI=$(ui)
check "objs stopped: Vision paused shown in flight" "grep -q 'text=\"Vision paused · ' <<< \"\$UI\""

echo "== Pixel Vision Live (UDP 7017) and Road View"
vl() { $A logcat -d -s AquaOne:I | grep 'vision: camera' | tail -1; }
setup $SECRET "" '<boolean name="vision_live" value="true" /><boolean name="road_view" value="true" />'; sleep 1; echo 0 > "$L.speed"; sleep 44 # parked: the start's self-test runs at 30 s
check "vision live: vlive tcp false after ok" "logq 0 'T(\"vlive\")[0] == {\"t\": \"vlive\", \"tcp\": False}'"
check "vision live: transport UDP logged" "$A logcat -d -s AquaOne:I | grep -q 'vision: transport UDP'"
check "vision live: 20+ objs a second over UDP, none dropped for source, size, s or JSON" "vl | grep -qE 'objs (2[0-9]|3[0-9])\.[0-9]/s received, transport UDP' && vl | grep -qE 'dropped: source 0, size 0, seq [0-9]+, open [0-9]+, s 0, json 0'"
check "self-test: the Vision Live line passes (20+ a second, age p50 under 150 ms, UDP)" "st 'pass  Vision Live: [0-9.]+ objs/s, age on arrival p50 [0-9]+ ms, transport UDP'"
check "self-test: a Road View line (its offscreen p95) is logged and stored" "st '(pass|FAIL)  Road View self-test: p95 [0-9.]+ ms' && $A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -q 'name=\"road_test\">32 '"
check "Road View: parked, it isn't shown (in flight only)" "! $A logcat -d -s AquaOne:I | grep -q 'road view: shown'"
# The parked boarding screen never idles for uiautomator, so the offer is checked by tapping the Pixel tile (no 7016 here: it
# ends by itself, and the close path must still release in the background).
$A shell input tap 195 512; sleep 4
check "live camera: a tap on the Pixel tile opens it; closing releases in the background" "$A logcat -d -s AquaOne:I | grep -q 'video: opened' && $A logcat -d -s AquaOne:I | grep -q 'video: released after [0-9]* ms'"
touch "$L.noudp"; N=$(mark); sleep 4
check "UDP blocked: TCP fallback after 2 s, asked with vlive tcp true and logged" "logq $N 'C(\"vlive\") == [{\"t\": \"vlive\", \"tcp\": True}]' && $A logcat -d -s AquaOne:I | tail -50 | grep -q 'vision: transport TCP'"
sleep 16 # a Vision line (every 10 s) over 5 s of TCP only
check "TCP fallback: 20+ objs a second arrive as objv" "vl | grep -qE 'objs (2[0-9]|3[0-9])\.[0-9]/s received, transport TCP'"
rm -f "$L.noudp"; N=$(mark); sleep 3
check "UDP back: vlive tcp false, transport UDP logged" "logq $N 'C(\"vlive\") == [{\"t\": \"vlive\", \"tcp\": False}]' && $A logcat -d -s AquaOne:I | tail -50 | grep 'vision: transport' | tail -1 | grep -q UDP"
printf '%s\n' '[[1,"car",0.3,7.0,0,0]]' > "$L.vobjs"; echo 50 > "$L.speed"; sleep 9 # 7 m ahead at 50 km/h: 0.5 s
check "Captain Live from Vision Live: Keep your distance. once (Z from the bumper is the gap)" "[ \$(played 'Keep your distance\.' | wc -l) -eq 1 ]"
rm -f "$L.vobjs"
# Road View on the emulator: its own self-test misses 8 ms here (no GPU), so this session seeds a pass for this build to check the rest.
setup $SECRET "" '<boolean name="vision_live" value="true" /><boolean name="road_view" value="true" /><string name="road_test">32 pass seeded by link_e2e (the emulator misses the 8 ms p95)</string>'; sleep 20
check "Road View: shown in flight when switched on, over the main area (1154x684, drawn 1:1)" "$A logcat -d -s AquaOne:I | grep -q 'road view: shown' && $A logcat -d -s AquaOne:I | grep -q 'road view: surface 1154x684'"
UI=$(ui)
check "Road View: the speed stays visible over it (47-53), and the switch offers the Map" "grep -qE 'text=\"(4[7-9]|5[0-3])\"' <<< \"\$UI\" && grep -q 'text=\"Map\"' <<< \"\$UI\""
check "Road View: age at draw in the Vision line" "vl | grep -q 'age at draw p50 [0-9]* ms'"
B=$(grep -o 'text="Map"[^>]*bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]' <<< "$UI" | grep -oE '\[[0-9]+,[0-9]+\]' | head -1 | tr -d '[]' | tr ',' ' ')
$A shell input tap $(( ${B% *} + 40 )) $(( ${B#* } + 20 )); sleep 2
check "Road/Map switch: Map picked" "$A logcat -d -s AquaOne:I | grep -q 'road view: map picked'"
$A shell input tap $(( ${B% *} + 40 )) $(( ${B#* } + 20 )); sleep 2
check "Road/Map switch: back to Road" "[ \$($A logcat -d -s AquaOne:I | grep -c 'road view: shown') -ge 2 ]"
touch "$L.novision"; sleep 3
check "Vision paused: back to the Map" "$A logcat -d -s AquaOne:I | grep -q 'road view: map (vision paused)'"
rm -f "$L.novision"; sleep 3
check "Vision back: Road View again" "[ \$($A logcat -d -s AquaOne:I | grep -c 'road view: shown') -ge 3 ]"
sleep 70 # over a minute of drawing: the jank guard's first judgement (Diagnostics › Road View, logged every 10 s)
J=$($A logcat -d -s AquaOne:I | grep -E 'road view: (state|switched off)' | tail -1); echo "  measured: ${J#*road view: }"
check "Road View jank: the speed number's thread under 1% over a minute of drawing (render % reported above)" "grep -qE 'main 0\.[0-9]%|render thread' <<< \"\$J\" && ! grep -q 'main thread' <<< \"\$J\""

echo "== The Pixel goes away"
pkill -f fake_pixel.py; sleep 40
check "speed falls back (no Pixel speed after it left)" "$A logcat -d -s AquaOne:I | tail -30 | grep 'speed ' | tail -1 | grep -qv 'from Pixel, known true'"
check "no crash" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"
$A shell cmd location set-location-enabled true
echo "== $pass passed, $fail failed"
[ $fail -eq 0 ]
