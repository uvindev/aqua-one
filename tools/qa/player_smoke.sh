#!/usr/bin/env bash
# Smoke test on the real player over adb Wi-Fi. Prints PASS/FAIL per check and saves screenshots.
# Usage: bash tools/qa/player_smoke.sh <ip:port> [out-dir]
# Never opens CarPlay/AirPlay/Android Auto: they turn the player's Wi-Fi into a hotspot and cut adb (tasks/lessons.md).
set -u
SERIAL="${1:?ip:port of the player}"
OUT="${2:-${TMPDIR:-/tmp}/aqua-smoke}"
A="$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb"
mkdir -p "$OUT"
pass=0; fail=0
adbp() { "$A" -s "$SERIAL" "$@"; }
check() { if eval "$2"; then echo "PASS  $1"; pass=$((pass+1)); else echo "FAIL  $1"; fail=$((fail+1)); fi; }
shot() { adbp exec-out screencap -p > "$OUT/$1.png"; }
top() { adbp shell dumpsys activity activities | grep -m1 mResumedActivity | sed 's/.*u0 //; s/ t[0-9]*}//'; }
tap() { adbp shell input tap "$1" "$2"; sleep "${3:-2}"; }
home() { adbp shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null; sleep 2; }

model=$(adbp shell getprop ro.product.model | tr -d '\r')
[ "$model" = "auto_rk_t20" ] || { echo "not the player ($model); refusing"; exit 2; }
echo "Aqua One $(adbp shell dumpsys package com.iamuvin.copilot | grep -m1 versionName | tr -d ' ') on $SERIAL"

adbp logcat -c
times=()
for i in 1 2 3; do
  adbp shell am force-stop com.iamuvin.copilot; sleep 3
  times+=("$(adbp shell am start -W -n com.iamuvin.copilot/.MainActivity | sed -n 's/TotalTime: //p' | tr -d '\r')")
  sleep 6
done
echo "cold start ms: ${times[*]}"
for t in "${times[@]}"; do check "cold start $t ms under 1500" "[ ${t:-9999} -lt 1500 ]"; done
sleep 12; shot 01_home

# Dock (1280×720): six tiles, centres at x ≈ 120 328 535 742 949 1157, y 640.
declare -a TILES=("535 Phone com.imotor.contacts" "742 Radio com.imotor.fmam" "949 Music com.imotor.btmusic")
for row in "${TILES[@]}"; do
  read -r x name pkg <<< "$row"
  tap "$x" 640 3; now=$(top); shot "tile_$name"
  check "$name tile opens $pkg" "[[ '$now' == $pkg/* ]]"
  # The co-pilot pill floats over other apps (Bubble): shown when no Aqua One screen is visible.
  [ "$name" = Radio ] && check "pill over $name" "adbp shell dumpsys window windows | grep -q 'Window{.*com.iamuvin.copilot}'"
  adbp shell input keyevent HOME; sleep 2
done
check "Home returns to Aqua One" "[[ '$(top)' == com.iamuvin.copilot/.MainActivity ]]"
check "CarPlay resolves (not launched)" "adbp shell cmd package resolve-activity --brief -n com.imotor.phoneconnect/.Carplay | grep -q Carplay"

# Limit chips persist across a restart.
tap 858 428 1; shot chip50
adbp shell am force-stop com.iamuvin.copilot; home; sleep 6; shot chip50_after_restart
tap 1011 428 1 # back to 70

# Car swipe (no crash), clock long-press opens System.
adbp shell input swipe 600 350 250 350 300; sleep 1; shot swipe
adbp shell input swipe 110 50 110 52 900; sleep 3
check "clock long-press opens System" "[[ '$(top)' == com.iamuvin.copilot/.SystemActivity ]]"
shot system; adbp shell input keyevent BACK; sleep 2

# Navigate and More (3×3 grid; tile centres x 224 639 1054, y 200 400 600; CarPlay at 224,600 is skipped).
tap 120 640; shot navigate; adbp shell input keyevent BACK; sleep 1
for cell in "224 200 trips" "639 200 fuel" "1054 200 reminders" "224 400 parked" "639 400 weather" "1054 400 telegram"; do
  read -r x y name <<< "$cell"
  tap 1136 640; tap "$x" "$y"; shot "more_$name"; adbp shell input keyevent BACK; sleep 1
done
tap 1136 640; tap 639 600 3
check "More › Stock apps opens the drawer" "[[ '$(top)' == com.iamuvin.copilot/.AppsActivity ]]"
shot apps; adbp shell input keyevent BACK; sleep 2

# Speed sources registered with LocationManager.
loc=$(adbp shell dumpsys location)
for src in gps network passive fused; do
  check "listening on $src" "grep -q 'UpdateRecord\[$src [0-9]*/com.iamuvin.copilot' <<< \"\$loc\""
done
check "GnssStatus listener" "grep -A8 'GnssStatus Listeners' <<< \"\$loc\" | grep -q copilot"

# Health.
pid=$(adbp shell pidof com.iamuvin.copilot | tr -d '\r')
crashes=$(adbp logcat -b crash -d | grep -ciE 'copilot|iamuvin')
check "no Aqua One crash" "[ $crashes -eq 0 ]"
adbp logcat -d '*:W' | grep " $pid " | grep -viE 'chatty|InputMethod' > "$OUT/warnings.txt"
echo "app warnings: $(wc -l < "$OUT/warnings.txt") lines (see $OUT/warnings.txt)"
pss=$(adbp shell dumpsys meminfo com.iamuvin.copilot | sed -n 's/.*TOTAL PSS: *\([0-9]*\).*/\1/p')
echo "memory: $((pss / 1024)) MB PSS"
echo "---- $pass passed, $fail failed. Screenshots: $OUT"
[ $fail -eq 0 ]
