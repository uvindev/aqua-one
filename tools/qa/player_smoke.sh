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

# 0.8.0 cockpit (1280×720): rail x 56; app grid (middle column) row 1 y 596: Navigate 516, Music 629, Radio 741, Phone 854.
declare -a TILES=("629 Music com.imotor.btmusic" "741 Radio com.imotor.fmam" "854 Phone com.imotor.contacts")
for row in "${TILES[@]}"; do
  read -r x name pkg <<< "$row"
  tap "$x" 596 3; now=$(top); shot "app_$name"
  check "$name opens $pkg" "[[ '$now' == $pkg/* ]]"
  # The co-pilot pill floats over other apps (Bubble): shown when no Aqua One screen is visible.
  [ "$name" = Radio ] && check "pill over $name" "adbp shell dumpsys window windows | grep -q 'Window{.*com.iamuvin.copilot}'"
  adbp shell input keyevent HOME; sleep 2
done
check "Home returns to Aqua One" "[[ '$(top)' == com.iamuvin.copilot/.MainActivity ]]"
check "CarPlay resolves (not launched)" "adbp shell cmd package resolve-activity --brief -n com.imotor.phoneconnect/.Carplay | grep -q Carplay"

# Settings sheet (rail, bottom): limit chips persist across a restart. Chips y 190: 50 185, 70 488, 120 791, 150 1094.
tap 56 660 1; tap 185 190 1; shot chip50
adbp shell am force-stop com.iamuvin.copilot; home; sleep 6; tap 56 660 1; shot chip50_after_restart
tap 488 190 1 # back to 70
tap 1208 72 1 # close

# Car swipe (no crash), clock long-press opens System.
adbp shell input swipe 330 160 150 160 300; sleep 1; shot swipe
adbp shell input swipe 140 45 140 47 900; sleep 3
check "clock long-press opens System" "[[ '$(top)' == com.iamuvin.copilot/.SystemActivity ]]"
shot system; adbp shell input keyevent BACK; sleep 2

# Rail sheets: Navigate, Trips, Messages, Weather; the In flight preview and back to Home.
for cell in "248 navigate" "308 trips" "368 messages" "428 weather"; do
  read -r y name <<< "$cell"; tap 56 "$y"; shot "rail_$name"; adbp shell input keyevent BACK; sleep 1
done
tap 56 188; shot in_flight_preview; tap 56 128
# Settings › Stock apps (sheet row y 350: System 185, Stock apps 488, CarPlay 791 skipped, Parked 1094).
tap 56 660 1; tap 488 350 3
check "Settings › Stock apps opens the drawer" "[[ '$(top)' == com.iamuvin.copilot/.AppsActivity ]]"
shot apps; adbp shell input keyevent BACK; sleep 2

# Speed sources: never run `dumpsys location` here. On this player it calls IGnssDebug::getDebugData, which the GNSS
# HAL doesn't implement: the HAL aborts and restarts, and GPS loses its fix (tasks/lessons.md, 2026-12-02).
# Unknown ("speed —") with no source, or a known speed with its source ("speed 0 from Pixel") once the Pixel is linked.
check "speed log line" "adbp logcat -d -s AquaOne | grep -qE 'speed (—|[0-9]+ from )'"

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
