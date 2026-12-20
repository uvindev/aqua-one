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
setup() { # code [answer]
  pkill -f fake_pixel.py; sleep 0.5; : > "$L"
  nohup "$PY" -I "$R/tools/qa/fake_pixel.py" "$SECRET" "$L" "what is the capital of france" "${2:-Paris, captain.}" >/dev/null 2>&1 & sleep 1
  $A shell am force-stop com.iamuvin.copilot
  $A shell "run-as com.iamuvin.copilot sh -c 'mkdir -p shared_prefs && cat > shared_prefs/aqua.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="name">Uvin</string><string name="plate">CAC 7014</string><string name="home">6.8406,79.8712</string>
<string name="link_host">10.0.2.2</string><string name="link_secret">$1</string></map>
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

echo "== The Pixel goes away"
pkill -f fake_pixel.py; sleep 40
check "speed falls back (no Pixel speed after it left)" "$A logcat -d -s AquaOne:I | tail -30 | grep 'speed ' | tail -1 | grep -qv 'from Pixel, known true'"
check "no crash" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"
$A shell cmd location set-location-enabled true
echo "== $pass passed, $fail failed"
[ $fail -eq 0 ]
