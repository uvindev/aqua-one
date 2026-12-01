#!/usr/bin/env bash
# Linking replies, from an unlinked car: private /start (bare, wrong code, right code, code again) and /start in a
# group topic before and after /link. Debug build on emulator-5600 against tools/qa/fake_telegram.py, never the real API.
# Run: bash tools/qa/link_e2e.sh
set -u
R="$(cd "$(dirname "$0")/../.." && pwd)"
export ANDROID_SERIAL=emulator-5600; A=$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb; F=http://127.0.0.1:8081
G=-1001234; U=42; CODE=482913
pass=0; fail=0
check() { if eval "$2"; then echo "PASS  $1"; pass=$((pass+1)); else echo "FAIL  $1"; fail=$((fail+1)); fi; }
has() { curl -s $F/calls | python3 -c "import json,sys; c=json.load(sys.stdin); sys.exit(0 if any($1 for x in c for p in [x['p']]) else 1)"; }
push() { curl -s -X POST $F/push -d "$1" >/dev/null; }
priv() { push "{\"chat\":{\"id\":999,\"type\":\"private\"},\"from\":{\"id\":$U},\"text\":\"$1\"}"; }
topic() { python3 -c "import json,sys; print(json.dumps({'chat':{'id':$G,'type':'supergroup','is_forum':True},'from':{'id':$U},'message_thread_id':int(sys.argv[1]),'is_topic_message':True,'reply_to_message':{'message_id':int(sys.argv[1]),'forum_topic_created':{'name':sys.argv[2]}},'text':sys.argv[3]}))" "$@"; }
wait_poll() { sleep 22; }

pkill -f fake_telegram.py; sleep 0.5; nohup python3 "$R/tools/qa/fake_telegram.py" 8081 >/dev/null 2>&1 & sleep 1
$A uninstall com.iamuvin.copilot >/dev/null 2>&1; $A install "$R/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
for p in ACCESS_FINE_LOCATION RECORD_AUDIO; do $A shell pm grant com.iamuvin.copilot android.permission.$p; done
until=$(( $(date +%s) * 1000 + 600000 ))
$A shell "run-as com.iamuvin.copilot sh -c 'mkdir -p shared_prefs && cat > shared_prefs/aqua.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="name">Uvin</string><string name="plate">CAC 7014</string>
<string name="tg_api">http://10.0.2.2:8081/bot</string><string name="tg_token">TEST:token</string><string name="tg_bot">AquaOneHQ_bot</string>
<string name="tg_code">$CODE</string><long name="tg_link_until" value="$until" /></map>
EOF
$A logcat -c; $A shell am start -n com.iamuvin.copilot/.MainActivity >/dev/null; sleep 4

echo "== Private chat, before the link"
priv "/start"; priv "/start 000000"; wait_poll
check "bare /start (the Start button) gets the code hint" "has \"p.get('chat_id')=='999' and p.get('text','').startswith('Send /start and the 6-digit code')\""
check "wrong code gets 'doesn't match'" "has \"p.get('text','').startswith(\\\"That code doesn't match\\\")\""
push "$(topic 11 Launcher /start@AquaOneHQ_bot)"; wait_poll
check "group /start before the link is ignored (no private link yet)" "! has \"p.get('text','').startswith('Aqua One here. Link this group')\""
priv "/start $CODE"; wait_poll; wait_poll
check "right code links and replies" "has \"p.get('chat_id')=='999' and p.get('text','').startswith('Linked to Aqua One')\""
check "the code never appears in a reply" "! has \"'$CODE' in p.get('text','')\""

echo "== Group topic"
push "$(topic 11 Launcher /start@AquaOneHQ_bot)"; wait_poll
check "/start in a topic of an unlinked group says to /link" "has \"p.get('message_thread_id')=='11' and p.get('text','').startswith('Aqua One here. Link this group')\""
push "$(topic 11 Launcher /link)"; wait_poll
push "$(topic 11 Launcher /start@AquaOneHQ_bot)"; push "$(topic 15 'Fuel & Costs' /link)"; wait_poll
push "$(topic 15 'Fuel & Costs' /start)"; wait_poll; wait_poll
check "/start in a linked topic answers in that topic" "has \"p.get('message_thread_id')=='11' and p.get('text','').startswith('Aqua One here.') and '/status' in p.get('text','') and 'Link this group' not in p.get('text','')\""
check "/start in Fuel & Costs shows /fuel" "has \"p.get('message_thread_id')=='15' and '/fuel 5000' in p.get('text','')\""

echo "== Private chat, after the link"
priv "/start $CODE"; wait_poll; wait_poll
check "the pairing code again says already linked" "has \"p.get('text','').endswith('is already linked to this chat.')\""
check "no crash" "! $A logcat -d -s AndroidRuntime:E | grep -q FATAL"
echo "== $pass passed, $fail failed"
