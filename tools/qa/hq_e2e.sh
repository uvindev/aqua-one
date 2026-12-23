#!/usr/bin/env bash
# Aqua One HQ end to end: debug build on the emulator (emulator-5600) against tools/qa/fake_telegram.py. Prints PASS/FAIL per check. Run: bash tools/qa/hq_e2e.sh
set -u
R="$(cd "$(dirname "$0")/../.." && pwd)"
export ANDROID_SERIAL=emulator-5600; A=$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb; F=http://127.0.0.1:8081
G=-1001234; U=42
VER=$(sed -nE 's/.*versionName = "([^"]+)".*/\1/p' "$R/app/build.gradle.kts")
pass=0; fail=0
check() { if eval "$2"; then echo "PASS  $1"; pass=$((pass+1)); else echo "FAIL  $1"; fail=$((fail+1)); fi; }
calls() { curl -s $F/calls; }
q() { calls | python3 -c "import json,sys; c=json.load(sys.stdin); $1"; }
push() { curl -s -X POST $F/push -d "$1" >/dev/null; }
topic_msg() { # thread name text [user]
  python3 -c "import json,sys; print(json.dumps({'chat':{'id':$G,'type':'supergroup','is_forum':True},'from':{'id':int(sys.argv[4])},'message_thread_id':int(sys.argv[1]),'is_topic_message':True,'reply_to_message':{'message_id':int(sys.argv[1]),'forum_topic_created':{'name':sys.argv[2]}},'text':sys.argv[3]}))" "$1" "$2" "$3" "${4:-$U}"; }
nmea() { # lat lon knots course
  python3 - "$@" <<'PY'
import sys, functools, time
la, lo, kn, co = map(float, sys.argv[1:5])
def dm(v, w): d = int(abs(v)); return f"{d:0{w}d}{(abs(v)-d)*60:07.4f}"
t = time.gmtime(); body = f"GPRMC,{time.strftime('%H%M%S',t)}.00,A,{dm(la,2)},N,{dm(lo,3)},E,{kn:.1f},{co:.1f},{time.strftime('%d%m%y',t)},,,A"
print("$%s*%02X" % (body, functools.reduce(lambda a, ch: a ^ ord(ch), body, 0)))
PY
}
drive() { # seconds kmh startLat
  local la=$3; local kn; kn=$(python3 -c "print($2/1.852)")
  for i in $(seq 1 $1); do la=$(python3 -c "print($la + $2/3.6/111320)"); $A emu geo fix 79.8612 $la 0 8 $kn >/dev/null; sleep 1; done
}
wait_poll() { sleep 22; }

pkill -f fake_telegram.py; sleep 0.5; nohup python3 "$R/tools/qa/fake_telegram.py" 8081 >/dev/null 2>&1 & sleep 1
$A uninstall com.iamuvin.copilot >/dev/null 2>&1; $A install "$R/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
for p in ACCESS_FINE_LOCATION RECORD_AUDIO; do $A shell pm grant com.iamuvin.copilot android.permission.$p; done
$A shell appops set com.iamuvin.copilot SYSTEM_ALERT_WINDOW allow; $A shell cmd notification allow_listener com.iamuvin.copilot/com.iamuvin.copilot.CarListener
$A shell cmd package set-home-activity com.iamuvin.copilot/.MainActivity >/dev/null
$A shell "run-as com.iamuvin.copilot sh -c 'mkdir -p shared_prefs && cat > shared_prefs/aqua.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="name">Uvin</string><string name="plate">ABC 1234</string>
<string name="tg_api">http://10.0.2.2:8081/bot</string><string name="tg_token">TEST:token</string><string name="tg_bot">AquaOneHQ_bot</string>
<long name="tg_chat" value="999" /><long name="tg_user" value="$U" /><string name="tg_user_name">@uvin</string><int name="speed_alert" value="50" /></map>
EOF
$A emu geo fix 79.8612 6.9271 0 8 0 >/dev/null
$A logcat -c; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null; sleep 4

echo "== Linking"
# Real-group variants: an emoji in the name, "and" for "&", and /link@bot <name> sent as a reply to another message
# (so reply_to_message has no forum_topic_created).
n=11; for t in "Launcher" "🚗 Trips" "Parked" "Alerts" "Fuel and Costs" "Service & Reminders" "Voice Notes"; do push "$(topic_msg $n "$t" /link)"; n=$((n+1)); done
push "$(python3 -c "import json; print(json.dumps({'chat':{'id':$G,'type':'supergroup','is_forum':True},'from':{'id':$U},'message_thread_id':18,'is_topic_message':True,'reply_to_message':{'message_id':555,'text':'hello'},'text':'/link@AquaOneHQ_bot Wrapped & Stats'}))")"
push "$(topic_msg 19 System /link)"
push "$(topic_msg 14 Alerts /link 77)"
push "$(python3 -c "import json; print(json.dumps({'chat':{'id':$G,'type':'supergroup'},'from':{'id':$U},'text':'/link'}))")"
push "$(python3 -c "import json; print(json.dumps({'chat':{'id':$G,'type':'supergroup','is_forum':True},'from':{'id':$U},'message_thread_id':5,'reply_to_message':{'message_id':5,'text':'x'},'text':'/link Trips'}))")"
push "$(topic_msg 30 'Random chat' /link)"
wait_poll 14
check "9 topics linked, each reply in its own thread" "q \"r=[x for x in c if x['m']=='sendMessage' and x['p'].get('text','').startswith('Linked:')]; sys.exit(0 if sorted(int(x['p']['message_thread_id']) for x in r)==list(range(11,20)) else 1)\""
check "/link from another user ignored (still exactly 9 Linked replies)" "q \"sys.exit(0 if len([x for x in c if x['p'].get('text','').startswith('Linked:')])==9 else 1)\""
check "/link outside a topic gets the help line" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Send /link inside') for x in c) else 1)\""
check "/link as a reply in General (thread id, not a topic) gets the help line in General, links nothing" "q \"h=[x for x in c if x['p'].get('text','').startswith('Send /link inside')]; sys.exit(0 if len(h)==2 and all('message_thread_id' not in x['p'] for x in h) and not any(x['p'].get('message_thread_id')=='5' for x in c) else 1)\""
check "/link in an unknown topic asks for /link <name>" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Which topic is this?') and x['p'].get('message_thread_id')=='30' for x in c) else 1)\""
check "emoji name, 'and' for '&', and /link@bot <name> as a reply all link" "q \"t={x['p']['message_thread_id']:x['p']['text'] for x in c if x['p'].get('text','').startswith('Linked:')}; sys.exit(0 if t.get('12','').startswith('Linked: Trips.') and t.get('15','').startswith('Linked: Fuel & Costs.') and t.get('18','').startswith('Linked: Wrapped & Stats.') else 1)\""
check "bot is admin: no admin warning" "q \"sys.exit(0 if not any('Make the bot an admin' in x['p'].get('text','') for x in c) else 1)\""
curl -s -X POST $F/notadmin >/dev/null; push "$(topic_msg 11 Launcher /link)"; wait_poll
check "bot not admin: /link reply says to make it an admin that can pin" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Linked: Launcher.') and 'Make the bot an admin' in x['p'].get('text','') for x in c) else 1)\""
check "version message routed to System (thread 19)" "q \"sys.exit(0 if any('installed' in x['p'].get('text','') and x['p'].get('message_thread_id')=='19' for x in c) else 1)\""

echo "== Launcher card"
wait_poll 12
check "card posted in Launcher with startapp button, then pinned" "q \"s=[x for x in c if x['m']=='sendMessage' and x['p'].get('message_thread_id')=='11' and 'startapp=' in x['p'].get('reply_markup','')]; p=[x for x in c if x['m']=='pinChatMessage']; sys.exit(0 if s and p else 1)\""
check "startapp snapshot <= 512 chars, base64url" "q \"import re,json; s=[x for x in c if x['m']=='sendMessage' and 'startapp=' in x['p'].get('reply_markup','')][0]; u=json.loads(s['p']['reply_markup'])['inline_keyboard'][0][0]['url']; v=u.split('startapp=')[1]; print('     startapp length',len(v)); sys.exit(0 if len(v)<=512 and re.fullmatch('[A-Za-z0-9_-]+',v) else 1)\""
check "no second card edit within 60 s" "q \"sys.exit(0 if len([x for x in c if x['m']=='editMessageText'])==0 else 1)\""

echo "== Topic commands"
push "$(topic_msg 15 'Fuel & Costs' '/fuel 5000')"; push "$(topic_msg 15 'Fuel & Costs' '/fuel abc')"
push "$(topic_msg 16 'Service & Reminders' '/remind oil 5000km')"; push "$(topic_msg 16 'Service & Reminders' '/done oil')"
push "$(topic_msg 16 'Service & Reminders' '/remind licence 2027-03-15')"
push "$(topic_msg 17 'Voice Notes' 'Pick up milk on the way home')"; push "$(topic_msg 17 'Voice Notes' 'I am not Uvin' 77)"
push "$(topic_msg 19 'System' '/version')"
wait_poll; wait_poll # replies go out at the poll after the one that read the command
check "/fuel 5000 logged, reply in Fuel & Costs" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Logged Rs 5,000') and x['p'].get('message_thread_id')=='15' for x in c) else 1)\""
check "/fuel abc gets usage, not a log" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Send /fuel 5000') for x in c) else 1)\""
check "/remind + /done oil replies in Service & Reminders" "q \"t=[x['p']['text'] for x in c if x['p'].get('message_thread_id')=='16']; print('     ', t); sys.exit(0 if any(s.startswith('Reminder set: Oil in 5,000 km') for s in t) and any(s.startswith('Done: oil. Next: Oil in 5,000 km') for s in t) else 1)\""
check "voice note saved once (other user ignored)" "q \"sys.exit(0 if len([x for x in c if x['p'].get('text','').startswith('Saved.')])==1 else 1)\""
check "/version replies in System" "q \"sys.exit(0 if any(' $VER (' in x['p'].get('text','') for x in c if x['p'].get('message_thread_id')=='19' and 'installed' not in x['p'].get('text','')) else 1)\""

echo "== Private /start actions from the group's Mini App"
X=$(q "import json,base64; s=[x for x in c if x['m']=='sendMessage' and 'startapp=' in x['p'].get('reply_markup','')][-1]; u=json.loads(s['p']['reply_markup'])['inline_keyboard'][0][0]['url'].split('startapp=')[1]; print(json.loads(base64.urlsafe_b64decode(u+'='*(-len(u)%4)))['x'])")
echo "     card nonce: $X"
push '{"chat":{"id":999,"type":"private"},"from":{"id":42},"text":"/start say_SGVsbG8gZnJvbSBhIHN0cmFuZ2Vy"}'
push "{\"chat\":{\"id\":999,\"type\":\"private\"},\"from\":{\"id\":42},\"text\":\"/start go_${X}_R2FsbGUgRmFjZSBHcmVlbg\"}"
push "{\"chat\":{\"id\":999,\"type\":\"private\"},\"from\":{\"id\":42},\"text\":\"/start nonsense_${X}\"}"
wait_poll
check "forged link without the card's nonce refused" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('That button has expired') for x in c) else 1)\" && ! $A logcat -d -s AquaOne:D | grep -q 'stranger'"
check "/start go_<nonce>_<b64> asks for a Confirm tap, nothing done yet" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Send the car to: Galle Face Green?') and 'ok_' in x['p'].get('reply_markup','') for x in c) and not any(x['p'].get('text','').startswith('Sent to the car') for x in c) else 1)\""
CB=$(q "import json; m=[x for x in c if x['p'].get('text','').startswith('Send the car to')][-1]; print(json.loads(m['p']['reply_markup'])['inline_keyboard'][0][0]['callback_data'])")
curl -s -X POST $F/pushupdate -d "{\"callback_query\":{\"id\":\"c1\",\"from\":{\"id\":77},\"message\":{\"chat\":{\"id\":999}},\"data\":\"$CB\"}}" >/dev/null
wait_poll
check "Confirm tapped by someone else is ignored" "q \"sys.exit(0 if not any(x['p'].get('text','').startswith('Sent to the car: Galle Face Green') for x in c) else 1)\""
curl -s -X POST $F/pushupdate -d "{\"callback_query\":{\"id\":\"c2\",\"from\":{\"id\":42},\"message\":{\"chat\":{\"id\":999}},\"data\":\"$CB\"}}" >/dev/null
wait_poll; wait_poll # the reply goes out at the poll after the tap
check "Uvin's Confirm sets the destination, callback answered" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Sent to the car: Galle Face Green') for x in c) and any(x['m']=='answerCallbackQuery' for x in c) else 1)\""
curl -s -X POST $F/pushupdate -d "{\"callback_query\":{\"id\":\"c3\",\"from\":{\"id\":42},\"message\":{\"chat\":{\"id\":999}},\"data\":\"$CB\"}}" >/dev/null
wait_poll
check "a used confirmation is dead (one use)" "q \"sys.exit(0 if len([x for x in c if x['p'].get('text','').startswith('Sent to the car: Galle Face Green')])==1 and any(x['p'].get('text','')=='That confirmation has expired.' for x in c) else 1)\""
check "snapshot names the bot (b)" "q \"import json,base64; s=[x for x in c if x['m'] in ('sendMessage','editMessageText') and 'startapp=' in x['p'].get('reply_markup','')][-1]; u=json.loads(s['p']['reply_markup'])['inline_keyboard'][0][0]['url'].split('startapp=')[1]; sys.exit(0 if json.loads(base64.urlsafe_b64decode(u+'='*(-len(u)%4))).get('b')=='AquaOneHQ_bot' else 1)\""

echo "== A deleted topic doesn't stall the queue"
curl -s -X POST $F/failthread/15 >/dev/null
push "$(topic_msg 15 'Fuel & Costs' '/fuel 6000')"
push '{"chat":{"id":999,"type":"private"},"from":{"id":42},"text":"/where"}'
wait_poll; wait_poll
check "reply for the dead topic falls back to the private chat, tagged" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('[Fuel & Costs] Logged Rs 6,000') and x['p'].get('chat_id')=='999' for x in c) else 1)\""
check "the private /where reply behind it still arrives" "q \"sys.exit(0 if any(x['p'].get('chat_id')=='999' and 'maps.google.com' in x['p'].get('text','') and x['p'].get('text','').startswith(('Parked','Driving')) for x in c) else 1)\""
check "/start unknown action with a live nonce refused" "q \"sys.exit(0 if any(x['p'].get('text','')==\\\"That action isn't supported.\\\" for x in c) else 1)\""

echo "== Hazard mark (hold the car)"
$A shell input swipe 268 166 268 166 900; sleep 1  # hold the car (0.8.0: top of the left card)
check "hazard stored" "$A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -q 'hazards'"

echo "== Drive 1: trip, live location, speeding"
drive 26 60 6.9271
wait_poll 12
check "live location started in Parked (thread 13, live_period)" "q \"sys.exit(0 if any(x['m']=='sendLocation' and x['p'].get('message_thread_id')=='13' and 'live_period' in x['p'] for x in c) else 1)\""
check "speeding alert in Alerts (thread 14)" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Speeding:') and x['p'].get('message_thread_id')=='14' for x in c) else 1)\""
check "no hazard warning for the spot just marked" "q \"sys.exit(0 if not any('Hazard warning' in x['p'].get('text','') for x in c) else 1)\""
$A emu geo fix 79.8612 6.9310 0 8 0 >/dev/null; sleep 2 # stopped before ACC off: the emulator keeps replaying the last fix
$A shell input keyevent KEYCODE_SLEEP; wait_poll 14
check "landing report in Trips (thread 12)" "q \"r=[x['p']['text'] for x in c if x['p'].get('message_thread_id')=='12' and x['p'].get('text','').startswith('Trip:')]; print('     ', r[:1]); sys.exit(0 if r else 1)\""
check "live location stopped, final pin + Parked line in thread 13" "q \"sys.exit(0 if any(x['m']=='stopMessageLiveLocation' for x in c) and any(x['m']=='sendLocation' and 'live_period' not in x['p'] for x in c) and any(x['p'].get('text','').startswith('Parked at') for x in c) else 1)\""
$A shell input keyevent KEYCODE_WAKEUP; sleep 3; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null; sleep 3

echo "== Drive 2 past the hazard"
$A emu geo fix 79.8612 6.9255 0 8 0 >/dev/null; sleep 2
drive 12 40 6.9255
wait_poll 12
check "hazard warning in Alerts and spoken" "q \"sys.exit(0 if any('Hazard warning' in x['p'].get('text','') and x['p'].get('message_thread_id')=='14' for x in c) else 1)\" && $A logcat -d -s AquaOne:D | grep -q 'say: Hazard ahead'"

echo "== Card edits and repost"
sleep 50
check "card edited after 60 s (editMessageText)" "q \"sys.exit(0 if any(x['m']=='editMessageText' for x in c) else 1)\""
id=$(q "print([x for x in c if x['m']=='pinChatMessage'][-1]['p']['message_id'])"); curl -s -X POST $F/forget/$id >/dev/null
# One edit a minute, then the poll that notices, then send + pin: wait for the pin rather than a fixed time.
for i in $(seq 1 15); do sleep 10; q "sys.exit(0 if len([x for x in c if x['m']=='pinChatMessage'])>=2 else 1)" && break; done
check "deleted card is reposted and pinned again" "q \"sys.exit(0 if len([x for x in c if x['m']=='pinChatMessage'])>=2 else 1)\""

echo "== Briefing reads the voice note at the next start"
$A emu geo fix 79.8612 6.9255 0 8 0 >/dev/null; sleep 2   # stopped, as Drive 1 leaves it: no driving callouts over the greeting
echo "     notes waiting before restart: $($A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml | grep -c notes)"
$A logcat -c; $A shell am force-stop com.iamuvin.copilot; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null
for i in $(seq 1 35); do $A logcat -d -s AquaOne:D | grep 'say:' | grep -q 'Voice note: Pick up milk' && break; sleep 1; done  # greeting waits up to 20 s for the owner's phone
check "voice note spoken in the briefing" "$A logcat -d -s AquaOne:D | grep 'say:' | grep -q 'Voice note: Pick up milk on the way home'"
$A logcat -d -s AquaOne:D | grep 'say:' | grep -q 'Voice note: Pick up milk' || $A logcat -d -s AquaOne:D | grep 'say:' | sed 's/^/     said: /'

check "the greeting says the owner's name with no phone connected" "$A logcat -d -s AquaOne:D | grep 'say:' | grep -qE 'Good (morning|afternoon|evening), Oovin\\.'"

echo "== /wipe two-step"
$A logcat -c
push "$(topic_msg 19 System /wipe)"; wait_poll 13
code=$($A logcat -d -s AquaOne:D | grep -o 'wipe code [0-9]*' | tail -1 | grep -o '[0-9]*$')
check "/wipe asks for the on-screen code in System" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('To erase') and x['p'].get('message_thread_id')=='19' for x in c) else 1)\""
check "the code is never sent to Telegram" "! curl -s $F/calls | grep -q '$code'"
push "$(topic_msg 19 System '/wipe 000000')"; wait_poll 13
check "wrong code refused" "q \"sys.exit(0 if any(x['p'].get('text','').startswith(\\\"That code didn't match\\\") for x in c) else 1)\""
push "$(topic_msg 19 System "/wipe $code")"; wait_poll 13
check "old code is dead after a wrong try (no erase)" "$A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml 2>/dev/null | grep -q tg_token"
$A logcat -c; push "$(topic_msg 19 System /wipe)"; wait_poll 13
code=$($A logcat -d -s AquaOne:D | grep -o 'wipe code [0-9]*' | tail -1 | grep -o '[0-9]*$')
push "$(topic_msg 19 System "/wipe $code" 77)"; wait_poll 13
check "right code from another user ignored" "$A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml 2>/dev/null | grep -q tg_token"
push "$(topic_msg 19 System "/wipe $code")"; sleep 16
check "right code from Uvin erases the app" "! $A shell run-as com.iamuvin.copilot cat shared_prefs/aqua.xml 2>/dev/null | grep -q tg_token"
check "erase announced in System first" "q \"sys.exit(0 if any(x['p'].get('text','').startswith('Erasing') and x['p'].get('message_thread_id')=='19' for x in c) else 1)\""
check "no crash" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"
echo "== $pass passed, $fail failed"
