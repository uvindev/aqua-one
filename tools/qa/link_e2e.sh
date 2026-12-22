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
say() { $A logcat -d -s AquaOne:D | grep 'say:'; }
inject() { printf '%s\n' "$1" > "$L.cmd.tmp" && mv "$L.cmd.tmp" "$L.cmd"; } # one sealed line from the fake Pixel, sent within a second
mark() { wc -l < "$L" | tr -d ' '; }
# logq <from line> <python expression>: what the player sent since that line. R all, S snaps, P places, A acted; after(x) = snaps after x.
logq() { "$PY" -I - "$L" "$1" "$2" <<'EOP'
import json, sys
R = []
for l in open(sys.argv[1]).read().splitlines()[int(sys.argv[2]):]:
    try: R.append(json.loads(l))
    except ValueError: pass
S = [o["snap"] for o in R if o.get("t") == "snap"]; P = [o["p"] for o in R if o.get("t") == "places"]; A = [o for o in R if o.get("t") == "acted"]
def after(x): return [o["snap"] for o in R[R.index(x) + 1:] if o.get("t") == "snap"]
def first(t): return next((i for i, o in enumerate(R) if o.get("t") == t), 10**9)
# eval: only this script's own literal checks, as check() evals them
try: sys.exit(0 if eval(sys.argv[3]) else 1)
except Exception as e: print("  logq:", type(e).__name__, e); sys.exit(1)
EOP
}
setup() { # code [answer] [extra prefs XML]
  pkill -f fake_pixel.py; sleep 0.5; : > "$L"; rm -f "$L.speed" "$L.cmd" "$L.cmd.taken" "$L.heard"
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

echo "== Pairing and data"
setup $WRONG; sleep 15
check "a wrong secret: the car drops the impostor, no data flows" "grep -q '\"t\": \"hello\"' '$L' && ! grep -q '\"t\": \"auth\"' '$L' && ! $A logcat -d -s AquaOne:I | grep -q 'from Pixel'"
setup $SECRET; sleep 45 # past the briefing
check "the secret never crosses the network" "! grep -q '$SECRET' '$L' && grep -q '\"t\": \"auth\"' '$L'"
check "speed 47-53 from the Pixel" "$A logcat -d -s AquaOne:I | grep -o 'speed [0-9]* from Pixel' | tail -1 | grep -qE 'speed (4[7-9]|5[0-3]) '"
check "the player pings" "grep -q '\"t\": \"ping\"' '$L'"
check "car sync: a snap on connect, before the first ping, limit 50 as seeded" "logq 0 'first(\"snap\") < first(\"ping\") and S[0][\"sl\"] == 50'"
check "car sync: the snap carries vo (bool) and ob none" "logq 0 'isinstance(S[0][\"vo\"], bool) and S[0][\"ob\"] == \"none\"'"
check "car sync: places on connect, home first, then gym, valid coordinates" "logq 0 'first(\"places\") < first(\"ping\") and [x[\"n\"] for x in P[0]] == [\"home\", \"gym\"] and P[0][0][\"la\"] == 6.8406 and all(-90 <= x[\"la\"] <= 90 and -180 <= x[\"lo\"] <= 180 for x in P[0])'"
check "low Pixel battery said once" "[ \$(say | grep -c \"Pixel's battery is at 18 percent\") -eq 1 ]"
check "link secret wrapped at start: plain gone from prefs and logcat" "P=\$($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml); grep -q 'name=\"link_secret_w\"' <<< \"\$P\" && ! grep -q '$SECRET' <<< \"\$P\" && ! $A logcat -d | grep -q '$SECRET'"
check "bot token from the Pixel stored wrapped (car had none), never plain in prefs or logcat" "P=\$($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml); grep -q 'name=\"tg_token_w\"' <<< \"\$P\" && ! grep -q '123456789:' <<< \"\$P\" && ! $A logcat -d | grep -q '123456789:AAAA'"
$A shell input swipe 600 300 600 300 50 >/dev/null # wake; boarding shows when parked, but we're moving: in flight
$A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; UI=$($A shell cat /sdcard/ui.xml)
check "in-flight screen shows the Pixel speed" "grep -qE 'text=\"(4[7-9]|5[0-3])\"' <<< \"\$UI\""
check "altitude from the Pixel barometer (14 m)" "grep -q 'text=\"14 m\"' <<< \"\$UI\""

echo "== Ask Captain Aqua"
$A shell input tap 937 45; sleep 8 # the voice pill
check "listen sent to the Pixel" "grep -q '\"t\": \"listen\"' '$L'"
check "the question went to Gemini on the Pixel" "grep -q '\"q\": \"what is the capital of france\"' '$L'"
check "the prompt carries no coordinates, plate or name" "! grep '\"t\": \"ask\"' '$L' | grep -qiE '[0-9]+\\.[0-9]{3,}|CAC|7014|uvin'"
check "Captain Aqua speaks the answer" "say | grep -q 'Paris, captain.'"
setup $SECRET 429; sleep 40; $A shell input tap 937 45; sleep 8
check "429: the built-in offline line, no retry" "say | grep -q 'flight computer is busy' && [ \$(grep -c '\"t\": \"ask\"' '$L') -eq 1 ]"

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
echo 0 > "$L.speed"; sleep 3; N=$(mark); inject '{"t":"crash","g":5.2,"kmh":46}'; sleep 3
check "crash: the cockpit countdown shows" "crash_shown"
check "crash: the countdown line is spoken" "say | grep -q 'Possible crash. If you.re all right'"
$A shell input tap 640 492; sleep 2
check "crash: Cancel hides it and tells the Pixel" "! crash_shown && logq $N 'any(o.get(\"t\") == \"crash_cancel\" for o in R)' && say | grep -q 'Cancelled. Glad you'"
N=$(mark); inject '{"t":"crash","g":4.4,"kmh":30}'; sleep 3
check "crash: a second countdown shows" "crash_shown"
inject '{"t":"crash_cancel"}'; sleep 3
check "crash: cancelled on the Pixel hides it, nothing sent back" "! crash_shown && ! logq $N 'any(o.get(\"t\") == \"crash_cancel\" for o in R)' && say | grep -q 'Crash call cancelled on the Pixel'"
$A shell input keyevent KEYCODE_SLEEP; sleep 8; $A shell input keyevent KEYCODE_WAKEUP; sleep 3
check "trip report: Smooth Landing, potholes and rain" "$A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -qE 'Smooth Landing 85 over 2 stops, 1 pothole hit, [0-9]+ min of rain\.'"

echo "== The Pixel goes away"
pkill -f fake_pixel.py; sleep 40
check "speed falls back (no Pixel speed after it left)" "$A logcat -d -s AquaOne:I | tail -30 | grep 'speed ' | tail -1 | grep -qv 'from Pixel, known true'"
check "no crash" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"
$A shell cmd location set-location-enabled true
echo "== $pass passed, $fail failed"
[ $fail -eq 0 ]
