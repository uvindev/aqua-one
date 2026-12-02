#!/usr/bin/env bash
# The iPhone's GPS through Telegram live location: debug build on the emulator against tools/qa/fake_telegram.py.
# Android's own location is switched off on the emulator, as on the player whose GPS reports nothing.
# Run: bash tools/qa/live_e2e.sh   (emulator-5600 running, debug APK built)
set -u
R="$(cd "$(dirname "$0")/../.." && pwd)"
export ANDROID_SERIAL=emulator-5600; A=$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb; F=http://127.0.0.1:8081
U=42; C=999
pass=0; fail=0
check() { if eval "$2"; then echo "PASS  $1"; pass=$((pass+1)); else echo "FAIL  $1"; fail=$((fail+1)); fi; }
sent() { curl -s $F/sent; }
upd() { curl -s -X POST $F/pushupdate -d "$1" >/dev/null; }
live() { # kind(message|edited_message) unix_s lat [extra-json]
  python3 -c "import json,sys; m={'message_id':500,'chat':{'id':$C,'type':'private'},'from':{'id':$U},'date':int(sys.argv[2])-60,
'location':{'latitude':float(sys.argv[3]),'longitude':79.8612,'live_period':28800,'horizontal_accuracy':6,'heading':0}}
m.update(json.loads(sys.argv[4]))
if sys.argv[1]=='edited_message': m['edit_date']=int(sys.argv[2])
print(json.dumps({sys.argv[1]:m}))" "$@"; }

pkill -f fake_telegram.py; sleep 0.5; nohup python3 "$R/tools/qa/fake_telegram.py" 8081 >/dev/null 2>&1 & sleep 1
$A uninstall com.iamuvin.copilot >/dev/null 2>&1; $A install "$R/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
for p in ACCESS_FINE_LOCATION RECORD_AUDIO; do $A shell pm grant com.iamuvin.copilot android.permission.$p; done
$A shell cmd location set-location-enabled false
$A shell "run-as com.iamuvin.copilot sh -c 'mkdir -p shared_prefs && cat > shared_prefs/aqua.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="name">Uvin</string><string name="plate">CAC 7014</string>
<string name="tg_api">http://10.0.2.2:8081/bot</string><string name="tg_token">TEST:token</string><string name="tg_bot">AquaOneHQ_bot</string>
<long name="tg_chat" value="$C" /><long name="tg_user" value="$U" /><string name="tg_user_name">@uvin</string></map>
EOF
$A logcat -c; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null; sleep 40  # past the start-up briefing

echo "== Live location at 50 km/h, a point every 2 s"
T=$(date +%s); la=6.9271
upd "$(live message $T $la '{}')"
for i in $(seq 1 15); do la=$(python3 -c "print($la + 50/3.6*2/111195)"); upd "$(live edited_message $((T+2*i)) $la '{}')"; sleep 2; done
spd=$($A logcat -d -s AquaOne:I | grep -o 'speed [0-9]* from iPhone' | tail -1 | grep -o '[0-9]*')
echo "     last logged: ${spd:-none} km/h from iPhone"
check "speed 47-53 km/h from the iPhone" "[ -n '$spd' ] && [ $spd -ge 47 ] && [ $spd -le 53 ]"
check "the car says it uses the iPhone's GPS, once" "[ \$(sent | grep -o \"Using your iPhone's GPS\" | wc -l) -eq 1 ]"
check "a live location is never taken as a destination" "! $A logcat -d -s AquaOne:D | grep 'say:' | grep -qiE 'destination|route to|shared location'"
check "long-polls (timeout 8) while the points flow" "curl -s $F/polls | grep -q 8"
check "the screen shows the speed" "$A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $A shell cat /sdcard/ui.xml | grep -qE 'text=\"(4[7-9]|5[0-3])\"'"

echo "== Edits that aren't locations are ignored"
upd "{\"edited_message\":{\"message_id\":501,\"chat\":{\"id\":$C,\"type\":\"private\"},\"from\":{\"id\":$U},\"date\":$T,\"edit_date\":$((T+40)),\"text\":\"/say edited twice\"}}"
sleep 6
check "an edited /say is not re-run" "! $A logcat -d -s AquaOne:D | grep 'say:' | grep -q 'edited twice'"
n0=$($A logcat -d -s AquaOne:I | grep -o 'iphone [0-9]*' | tail -1)
upd "$(live edited_message $((T+42)) 6.95 '{"from":{"id":77}}')"; sleep 12
check "another user's live location is ignored" "[ \"\$($A logcat -d -s AquaOne:I | grep -o 'iphone [0-9]*' | tail -1)\" = '$n0' ]"

echo "== Sharing stops"
sleep 20
check "speed shows '—' 15 s after the last point, never a made-up 0" "$A logcat -d -s AquaOne:I | tail -40 | grep 'speed' | tail -1 | grep -q 'speed — from iPhone'"
p0=$(curl -s $F/polls | python3 -c "import json,sys; print(len(json.load(sys.stdin)))"); sleep 30
p1=$(curl -s $F/polls | python3 -c "import json,sys; p=json.load(sys.stdin); print(len(p), p[-1])")
echo "     polls in 30 s after the share ended: $(( ${p1% *} - p0 )), last timeout ${p1#* }"
check "back to 10 s short polls after a minute (iPhone hotspot battery)" "[ '${p1#* }' = 0 ] && [ $(( ${p1% *} - p0 )) -le 6 ]"
check "no crash" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"
$A shell cmd location set-location-enabled true
echo "== $pass passed, $fail failed"
[ $fail -eq 0 ]
