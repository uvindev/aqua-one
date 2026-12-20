#!/usr/bin/env bash
# End-of-run setup of the real Pixel 8a over USB: install the release Link app, grant, push the keys, take screenshots.
# Run: bash tools/qa/pixel_setup.sh [out dir]   (default $TMPDIR/pixel-shots). Never prints a key: no set -x here.
set -euo pipefail
unset ANDROID_SERIAL # an exported emulator serial would confuse adb -d
R="$(cd "$(dirname "$0")/../.." && pwd)"
A="$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb"
P=com.iamuvin.copilot.link
OUT="${1:-${TMPDIR:-/tmp}/pixel-shots}"
UI=/data/local/tmp/aq_ui.xml
sh_() { "$A" -d shell "$@" | tr -d '\r'; }

echo "== 1. guard"
n=$("$A" devices -l | grep -cE '[[:space:]]device[[:space:]].*usb:' || true)
[ "$n" = 1 ] || { echo "need exactly one authorised USB device, found $n"; exit 1; }
model=$(sh_ getprop ro.product.model)
[ "$model" = "Pixel 8a" ] || { echo "USB device is '$model', not a Pixel 8a"; exit 1; }

echo "== 2. install"
apk="$R/link/app/build/outputs/apk/release/app-release.apk"
rel="$R/app/build/release/aqua-one-link.apk"
[ "$rel" -nt "$apk" ] && apk=$rel # the newer one: a fresh assembleRelease beats the last release's copy
[ -f "$apk" ] || { echo "no release Link APK: run tools/release.sh or assembleRelease in link/"; exit 1; }
echo "  $apk"
if ! res=$("$A" -d install -r "$apk" 2>&1); then
  if grep -qE 'UPDATE_INCOMPATIBLE|signatures do not match' <<<"$res"; then
    echo "A build signed with another key (a debug build) is installed. Uninstalling it wipes the pairing and the keys,"
    echo "so this script won't. Decide first, then uninstall by hand and rerun."
  else
    echo "$res"
  fi
  exit 1
fi

echo "== 3. grants"
for p in ACCESS_FINE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS RECORD_AUDIO READ_CALENDAR ACCESS_LOCAL_NETWORK; do
  sh_ pm grant "$P" "android.permission.$p" || echo "  grant failed: $p"
done
sh_ dumpsys deviceidle whitelist "+$P" || echo "  deviceidle whitelist failed"
sh_ dumpsys package "$P" | grep 'granted=true' || echo "  nothing granted"

echo "== 4. keys"
"$A" -d logcat -c
for pair in gemini_key:aqua-one-gemini bot_token:aqua-one-bot maps_key:aqua-one-google; do
  key=${pair%%:*}; item=${pair#*:}
  if ! security find-generic-password -s "$item" >/dev/null 2>&1; then echo "  $item not in Keychain, $key skipped"; continue; fi
  # Over stdin, never as adb arguments: Android 17's adbd writes an adb shell command line, extras and all, to logcat.
  # The value lives only in this pipe (tested 2026-12-20: the argument form logged a probe value, stdin didn't).
  printf 'am start --activity-clear-task -n %s/.SetupActivity --es %s %s\n' "$P" "$key" "$(security find-generic-password -s "$item" -w)" |
    "$A" -d shell >/dev/null 2>&1
  sleep 3
  echo "  $key sent"
done
sleep 4
# The tag may be renamed on this build: match the wording, not the tag. "setup:" leaves out "pair: secret stored".
"$A" -d logcat -d | tr -d '\r' | grep -E 'setup: .*stored' || echo "  no setup lines in logcat"

echo "== 5. screenshots"
orig=$(sh_ settings get system font_scale)
restore() {
  "$A" -d shell cmd statusbar collapse >/dev/null 2>&1 || true
  "$A" -d shell rm -f "$UI" >/dev/null 2>&1 || true
  if [ "$orig" = null ]; then "$A" -d shell settings delete system font_scale >/dev/null 2>&1 || true
  else "$A" -d shell settings put system font_scale "$orig" >/dev/null 2>&1 || true; fi
}
trap restore EXIT
shot() { "$A" -d exec-out screencap -p > "$1"; echo "  $1"; }
# The centre of the node whose content-desc is exactly $1 ("Home", not "Take me home"), as "x y".
centre() {
  "$A" -d shell uiautomator dump "$UI" >/dev/null
  "$A" -d exec-out cat "$UI" | tr '>' '\n' | grep -F "content-desc=\"$1\"" | head -1 |
    sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' |
    awk '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }'
}
# Docs' public test vector: PairActivity stores it only if Pair is tapped, and nothing here taps it.
DUMMY='aquaone-link://pair?k=paWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaU'
for scale in 1.0 1.5; do
  d="$OUT/$scale"; mkdir -p "$d"
  echo "-- font scale $scale"
  sh_ settings put system font_scale "$scale"
  sh_ am start -n "$P/.MainActivity" >/dev/null
  sleep 2
  for tab in Home Map Car Settings; do
    xy=$(centre "$tab" || true)
    [ -n "$xy" ] || { echo "  tab $tab not found, skipped"; continue; }
    # shellcheck disable=SC2086 # xy is "x y"
    sh_ input tap $xy
    sleep 2
    shot "$d/$(tr '[:upper:]' '[:lower:]' <<<"$tab").png"
  done
  sh_ "am start -a android.intent.action.VIEW -d '$DUMMY' -n $P/.PairActivity" >/dev/null
  sleep 2
  shot "$d/pair.png"
  sh_ input keyevent KEYCODE_BACK
  sh_ input keyevent KEYCODE_HOME # a Live Update chip hides while its app is in front
  sleep 1
  sh_ cmd statusbar expand-notifications
  sleep 2
  shot "$d/shade.png"
  sh_ cmd statusbar collapse
  sleep 1
  shot "$d/statusbar.png" # full screen: the status bar is its top strip
done

echo "== 6. out"
echo "$OUT"
find "$OUT" -name '*.png' | sort
