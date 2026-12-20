#!/usr/bin/env bash
# Car start and stop (0.8.3) on the emulator: ACC off/on as KEYCODE_SLEEP/WAKEUP with tools/qa/fake_pixel.py as the Pixel.
# LONG=3 cycles of 3 min off (parked) and SHORT=2 of 30 s off (driving at 50 km/h), then Wi-Fi off/on mid-session.
# Reads filesDir/starts.log. Run: bash tools/qa/wake_e2e.sh   (emulator-5600 running, debug APK built). Never on the player.
set -u
R="$(cd "$(dirname "$0")/../.." && pwd)"
export ANDROID_SERIAL=emulator-5600; A=$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb
L="${TMPDIR:-/tmp}/fake_pixel.log"; SECRET=paWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaU
PY=/private/tmp/claude-501/ftv/bin/python  # has the cryptography package
LONG=${LONG:-3}; SHORT=${SHORT:-2}; OFF=${OFF:-180}
pass=0; fail=0
check() { if eval "$2"; then echo "PASS  $1"; pass=$((pass+1)); else echo "FAIL  $1"; fail=$((fail+1)); fi; }
starts() { $A shell run-as com.iamuvin.copilot cat files/starts.log 2>/dev/null; }
trip0() { $A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -o 'name="trip">[^<]*' | grep -o '&quot;t0&quot;:[0-9]*' | grep -o '[0-9]*$'; }
# entry <n from the end> <python expression over m (marks in s), note>: one starts.log entry
entry() { starts | tail -n "$1" | head -1 | "$PY" -I -c '
import re, sys
line = sys.stdin.read().strip(); parts = line.split("  ", 1)[-1].split(" · ")
note = parts[0]; m = {k: float(v) for k, v in (re.match(r"(\w+) ([0-9.]+) s$", p).groups() for p in parts[1:])}
print("  ", line)
sys.exit(0 if eval(sys.argv[1]) else 1)' "$2"; }

pkill -f fake_pixel.py; sleep 0.5; : > "$L"; echo 0 > "$L.speed"; rm -f "$L.cmd" "$L.cmd.taken"
nohup "$PY" -I "$R/tools/qa/fake_pixel.py" "$SECRET" "$L" >/dev/null 2>&1 & sleep 1
$A uninstall com.iamuvin.copilot >/dev/null 2>&1; $A install "$R/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
for p in ACCESS_FINE_LOCATION RECORD_AUDIO; do $A shell pm grant com.iamuvin.copilot android.permission.$p; done
$A shell cmd location set-location-enabled false
$A shell am force-stop com.iamuvin.copilot
$A shell "run-as com.iamuvin.copilot sh -c 'mkdir -p shared_prefs && cat > shared_prefs/aqua.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="name">Uvin</string><string name="plate">ABC 1234</string><string name="home">6.9000,79.8500</string>
<string name="link_host">10.0.2.2</string><string name="link_secret">$SECRET</string></map>
EOF
$A logcat -c; $A shell input keyevent KEYCODE_WAKEUP; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null; sleep 95

echo "== Cold start (process start)"
check "cold start logged: cockpit drawn, link up, a Pixel fix" "entry 1 'note.startswith(\"cold boot\") and {\"cockpit\", \"link\", \"pixel\", \"fix\"} <= m.keys()'"

for ((i = 1; i <= LONG; i++)); do
  echo "== Long cycle $i: parked, ${OFF} s off"
  echo 0 > "$L.speed"; sleep 8
  $A shell input keyevent KEYCODE_SLEEP; sleep 3
  check "bye sent sealed at screen off" "[ \$(grep -c '\"t\": \"bye\"' '$L') -ge $i ]"
  sleep $((OFF - 3)); $A shell input keyevent KEYCODE_WAKEUP; sleep 95
  check "long wake: logo, greeting, link within 6 s of Wi-Fi, nothing over 30 s, last stop sent" \
    "entry 1 '\"same flight\" not in note and \"logo\" in m and \"greeting\" in m and m[\"link\"] - m.get(\"wifi\", 0) <= 6 and m[\"link\"] < 30 and m[\"fix\"] < 30 and \"last stop: sent\" in note'"
done

for ((i = 1; i <= SHORT; i++)); do
  echo "== Short cycle $i: driving, 30 s off"
  echo 50 > "$L.speed"; sleep 20; T0=$(trip0)
  $A shell input keyevent KEYCODE_SLEEP; sleep 30; $A shell input keyevent KEYCODE_WAKEUP; sleep 25
  check "30 s off: the same trip goes on (t0 $T0)" "[ -n '$T0' ] && [ \"\$(trip0)\" = '$T0' ]"
  echo 0 > "$L.speed"; sleep 70
  check "short wake: no logo, no greeting, same flight, link within 6 s" \
    "entry 1 '\"same flight\" in note and \"logo\" not in m and \"greeting\" not in m and m[\"link\"] - m.get(\"wifi\", 0) <= 6'"
done
check "start-up sequence (logo, greeting, 'is on') only at the cold start and the long wakes" "[ \$($A logcat -d -s AquaOne:I | grep -c 'start-up sequence') -eq $((LONG + 1)) ]"
check "no crash during the cycles" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"

echo "== Wi-Fi off and on mid-session (mobile data off too, so the link really drops)"
$A shell svc data disable; $A shell svc wifi disable; sleep 40
$A logcat -c; $A shell svc wifi enable; sleep 20
LOGW=$($A logcat -d -v epoch -s AquaOne:I)
W=$(grep -m1 'wifi up' <<< "$LOGW" | awk '{print $1}'); U=$(grep 'link up' <<< "$LOGW" | head -1 | awk '{print $1}')
echo "   wifi up $W, link up $U"
check "link back within 6 s of Wi-Fi up" "[ -n '$W' ] && [ -n '$U' ] && awk -v w=$W -v u=$U 'BEGIN { exit !(u - w <= 6 && u >= w - 1) }'"
$A shell svc data enable
check "no crash after Wi-Fi off and on" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"
echo "-- starts.log"; starts
$A shell cmd location set-location-enabled true
echo "== $pass passed, $fail failed"
[ $fail -eq 0 ]
