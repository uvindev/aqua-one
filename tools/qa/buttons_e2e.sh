#!/usr/bin/env bash
# A4: tap every cockpit control on the emulator, linked to tools/qa/fake_pixel.py, and check what each one does: a screen or
# view change, an activity started (logcat START u0), a spoken line (AquaOne say:), or an act/snap the fake Pixel saw.
# Bounds come from `dumpsys activity top` (each view's id, visibility and rect, made absolute here), not uiautomator: the
# boarding screen never goes idle (its ring animates while parked), so uiautomator dumps only work with a dialog up.
# Run: bash tools/qa/buttons_e2e.sh   (emulator-5600 running, debug APK built; outside the sandbox: adb and port 7014)
# PIXEL=1 adds the Link app's Drive tab on the real Pixel over USB (adb -d), for the in-car session; never on the emulator.
set -u
R="$(cd "$(dirname "$0")/../.." && pwd)"
export ANDROID_SERIAL=emulator-5600 FAKE_TOKEN=1; A=$HOME/.cache/byd-toolchain/android-sdk/platform-tools/adb
L="${TMPDIR:-/tmp}/fake_pixel.log"; SECRET=paWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaU
PY=/private/tmp/claude-501/ftv/bin/python  # has the cryptography package
OUT="${TMPDIR:-/tmp}/aqua-buttons"; mkdir -p "$OUT"; rm -f "$OUT"/*.png
APP=com.iamuvin.copilot; MAIN="$APP/.MainActivity"
pass=0; fail=0; skip=0; shot=0; FAILS=""; SKIPS=""
snap() { shot=$((shot+1)); $A exec-out screencap -p > "$OUT/$(printf %02d $shot)-$1.png"; }
check() { if eval "$2"; then echo "PASS  $1"; pass=$((pass+1)); else echo "FAIL  $1"; fail=$((fail+1)); FAILS="$FAILS\n  $1"; fi; }
untested() { echo "SKIP  $1"; skip=$((skip+1)); SKIPS="$SKIPS\n  $1"; } # no observable effect on the emulator: not a PASS
say() { $A logcat -d -s AquaOne:D | grep 'say:'; }
started() { $A logcat -d | grep 'START u0' | grep -q -- "$1"; } # an activity start since the last logcat -c
inject() { printf '%s\n' "$1" > "$L.cmd.tmp" && mv "$L.cmd.tmp" "$L.cmd"; } # one sealed line from the fake Pixel, sent within a second
mark() { wc -l < "$L" | tr -d ' '; }
prefs() { $A shell run-as $APP cat shared_prefs/aqua.xml; }
alive() { $A shell pidof $APP >/dev/null && ! $A logcat -d -s AndroidRuntime:E | grep -q "FATAL"; }
waitfor() { local i; for i in $(seq $(($1 * 2))); do eval "$2" && return 0; sleep 0.5; done; return 1; } # <s> <expr>
# logq <from line> <python expression>: what the car sent since that line (as in link_e2e). S snaps, A acted, T(type).
logq() { "$PY" -I - "$L" "$1" "$2" <<'EOP'
import json, re, sys
R = []
for l in open(sys.argv[1]).read().splitlines()[int(sys.argv[2]):]:
    try: R.append(json.loads(l))
    except ValueError: pass
S = [o["snap"] for o in R if o.get("t") == "snap"]; A = [o for o in R if o.get("t") == "acted"]; T = lambda t: [o for o in R if o.get("t") == t]
C = lambda t: [{k: v for k, v in o.items() if k != "cid"} for o in T(t)]  # 1.0.0 final: lines of a type without their cid (as in link_e2e)
cidok = lambda t: len(T(t)) > 0 and all(re.fullmatch("[0-9a-f]{16}", str(o.get("cid", ""))) for o in T(t))  # each carries a 16-hex cid
try: sys.exit(0 if eval(sys.argv[3]) else 1)  # only this script's own literal checks
except Exception as e: print("  logq:", type(e).__name__, e); sys.exit(1)
EOP
}
# The cockpit's views: "id vis left top right bottom sel" in screen pixels; vis is V only when the view and all its parents are.
tree() { $A shell dumpsys activity top > "$OUT/top.txt"; "$PY" -I - "$OUT/top.txt" "$MAIN" <<'EOP'
import re, sys
lines = open(sys.argv[1]).read().splitlines()
start = next((i for i, l in enumerate(lines) if l.strip().startswith("ACTIVITY " + sys.argv[2] + " ")), None)
if start is None: sys.exit(1)
V = re.compile(r'^( *)\S+\{[0-9a-f]+ (\S{9}) (\S{8}) (-?\d+),(-?\d+)-(-?\d+),(-?\d+)(?: #[0-9a-f]+ (\S+))?\}')
stack = []
for l in lines[start + 1:]:
    if l.startswith("TASK ") or l.strip().startswith("ACTIVITY "): break
    m = V.match(l)
    if not m: continue
    ind = len(m.group(1)); fl, pf = m.group(2), m.group(3); a, b, c, d = map(int, m.group(4, 5, 6, 7))
    while stack and stack[-1][0] >= ind: stack.pop()
    px, py, pv = stack[-1][1:] if stack else (0, 0, True)
    x, y, v = px + a, py + b, pv and fl[0] == "V"
    stack.append((ind, x, y, v))
    if (m.group(8) or "").startswith("app:id/"):
        print(m.group(8)[7:], "V" if v else (fl[0] if fl[0] != "V" else "H"), x, y, x + c - a, y + d - b, "S" if "S" in pf else "-")
EOP
}
row() { tree | grep "^$1 "; }
vis() { row "$1" | cut -d' ' -f2; }
isvis() { [ "$(vis "$1")" = V ]; }
sel() { [ "$(row "$1" | cut -d' ' -f7)" = S ]; }
# tap <id> [long]: the centre of its current bounds, read just before; refuses (returns 1) when the view isn't visible.
tap() { local r; r=$(row "$1"); set -- $r "${2:-}"
  [ "${2:-}" = V ] || { echo "  $1 not visible (${2:-missing})"; return 1; }
  local x=$((($3 + $5) / 2)) y=$((($4 + $6) / 2))
  if [ "${8:-}" = long ]; then $A shell input swipe $x $y $x $y 1500; else $A shell input tap $x $y; fi; }
drag() { local r; r=$(row "$1"); set -- $r; local x=$((($3 + $5) / 2)) y=$((($4 + $6) / 2)); $A shell input swipe $x $y $((x - 120)) $((y - 70)) 500; }
nwin() { $A shell dumpsys window windows | grep -E '^  Window #' | grep -c "u0 $APP/$APP.MainActivity}"; } # 2+: a dialog is up
# A dialog's title and text (uiautomator works while a dialog has the focus). The file is removed first: a failed dump leaves the old one.
dialog() { local i; for i in 1 2 3; do $A shell rm -f /sdcard/ui.xml; $A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  UI=$($A shell cat /sdcard/ui.xml 2>/dev/null) && [ -n "$UI" ] && return 0; sleep 1; done; UI=""; return 1; }
title() { dialog && grep -q "text=\"$1\" resource-id=\"android:id/alertTitle\"" <<< "$UI"; }
# A region's pixels, hashed (raw screencap: a header, then RGBA rows), to see a label change on a map with no tiles.
region() { $A exec-out screencap > "$OUT/raw"; "$PY" -I - "$OUT/raw" "$@" <<'EOP'
import hashlib, struct, sys
b = open(sys.argv[1], "rb").read(); w, h = struct.unpack("<II", b[:8]); off = len(b) - w * h * 4
x1, y1, x2, y2 = map(int, sys.argv[2:6])
print(hashlib.sha1(b"".join(b[off + (y * w + x1) * 4: off + (y * w + x2) * 4] for y in range(y1, y2))).hexdigest())
EOP
}
region_of() { local r; r=$(row "$1"); set -- $r; region $3 $4 $5 $6; }
# Back to the cockpit between taps: dialogs closed (BACK), our overlays closed by their own controls, outside apps stopped.
reset() {
  local i
  for i in 1 2 3; do [ "$(nwin)" -ge 2 ] || break; $A shell input keyevent BACK; sleep 0.7; done
  for p in com.google.android.apps.maps com.google.android.youtube com.android.chrome com.android.settings; do $A shell am force-stop $p; done
  $A shell am start -n "$MAIN" >/dev/null 2>&1; sleep 1
  isvis announce && tap annSkip >/dev/null
  isvis crash && tap crashCancel >/dev/null
  isvis pinSheet && tap mapBack >/dev/null
  isvis mapFullUi && tap mapBack >/dev/null
  isvis more && tap moreClose >/dev/null
  isvis boarding || tap railHome >/dev/null
  sleep 0.7; $A logcat -c
}
# ctl <name> <id> <check> [long]: tap the control, give it up to 6 s to show its effect, screenshot, the app still alive.
ctl() { reset; local N; N=$(mark); MARK=$N
  if tap "$2" "${4:-}"; then waitfor 6 "$3"; check "$1" "$3 && alive"; else check "$1 (not visible)" false; fi; snap "$1"; }

# ---- Setup: the car parked (speed 0), linked, places home, gym and office, limit 50.
pkill -f fake_pixel.py; sleep 0.5; : > "$L"; rm -f "$L.cmd" "$L.cmd.taken"; echo 0 > "$L.speed"; echo "what time is it" > "$L.heard"
nohup "$PY" -I "$R/tools/qa/fake_pixel.py" "$SECRET" "$L" "what time is it" "Paris, captain." >/dev/null 2>&1 & sleep 1
$A uninstall $APP >/dev/null 2>&1; $A install "$R/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
for p in ACCESS_FINE_LOCATION RECORD_AUDIO; do $A shell pm grant $APP android.permission.$p; done
$A shell cmd location set-location-enabled false
$A shell am force-stop $APP
$A shell "run-as $APP sh -c 'mkdir -p shared_prefs && cat > shared_prefs/aqua.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="name">Uvin</string><string name="plate">CAC 7014</string><string name="home">6.8406,79.8712</string>
<string name="link_host">10.0.2.2</string><string name="link_secret">$SECRET</string>
<string name="places">{"gym":"6.85123,79.86543","office":"6.91000,79.85000"}</string><int name="speed_limit" value="50" /></map>
EOF
$A logcat -c; $A shell am start -n "$MAIN" >/dev/null
echo "== Setup"
waitfor 20 "grep -q '\"t\": \"auth\"' '$L'"
check "linked to the fake Pixel (this run's instance: hello and auth in its log)" "grep -q '\"t\": \"hello\"' '$L' && grep -q '\"t\": \"auth\"' '$L'"
sleep 40 # past the greeting; the map is made after it
check "parked cockpit: boarding shows, the live map was made" "isvis boarding && $A logcat -d -s AquaOne:I | grep -q 'map: created'"
snap setup

echo "== Top bar"
if sel nightBtn; then first=dayBtn; second=nightBtn; else first=nightBtn; second=dayBtn; fi # the clock picks night or day
ctl "cabin lights: $first selects it" $first "sel $first && ! sel $second"
ctl "cabin lights: $second selects it back" $second "sel $second && ! sel $first"
ctl "bell: the Telegram sheet opens" bell "title Telegram"
ctl "clock long-press: System opens" clock "started 'cmp=$APP/.SystemActivity'" long
ctl "voice pill: listen goes to the Pixel, the heard question is answered" voice "logq \$MARK 'len(T(\"listen\")) == 1' && say | grep -q \"say: It's \""
reset; inject '{"t":"msg","id":"0a0b0c0d0e0f","from":"Nimal","app":"WhatsApp"}'
waitfor 8 "isvis turn"
ctl "turn card (message chip): msg_read with the message id" turn "logq \$MARK 'C(\"msg_read\") == [{\"t\": \"msg_read\", \"id\": \"0a0b0c0d0e0f\"}] and cidok(\"msg_read\")'"

echo "== Rail"
ctl "rail Flight: the in-flight screen" railFlight "isvis flight && ! isvis boarding"
tap railFlight >/dev/null; sleep 1; $A logcat -c
if tap next; then sleep 2; untested "media next (in flight): tapped, app alive=$(alive && echo yes || echo no); no media session on the emulator to skip"; else check "media next (not visible)" false; fi
snap next
ctl "rail Home: back to boarding" railHome "isvis boarding && ! isvis flight"
ctl "rail Navigate: the Navigate list with Home, Gym, Office" railNav "title Navigate && grep -q 'text=\"Gym\"' <<< \"\$UI\" && grep -q 'text=\"Office\"' <<< \"\$UI\" && grep -q 'text=\"Home\"' <<< \"\$UI\""
ctl "rail Trips: the Trips sheet" railTrips "title Trips"
ctl "rail Messages: the Telegram sheet" railMsg "title Telegram"
ctl "rail Weather: the Weather sheet" railWeather "title Weather"
ctl "rail Settings: the More sheet" railSettings "isvis more"

echo "== More (Settings sheet)"
more() { reset; tap railSettings >/dev/null; sleep 1; $A logcat -c; } # each More item starts from an open sheet
lim() { more; local N; N=$(mark); MARK=$N
  if tap limit$1; then waitfor 6 "sel limit$1 && prefs | grep -q 'name=\"speed_limit\" value=\"$1\"' && logq \$MARK 'any(x[\"sl\"] == $1 for x in S)'"
    check "More limit $1: chip selected, saved, the next snap has sl $1" "sel limit$1 && prefs | grep -q 'name=\"speed_limit\" value=\"$1\"' && logq $N 'any(x[\"sl\"] == $1 for x in S)' && alive"
  else check "More limit $1 (not visible)" false; fi; snap limit$1; }
for v in 70 120 150 50; do lim $v; done
more; tap moreTurb && sleep 1.5; check "More Turbulence: turns the call off" "prefs | grep -q 'name=\"turbulence\" value=\"false\"' && alive"; snap turbOff
tap moreTurb && sleep 1.5; check "More Turbulence: and back on" "prefs | grep -q 'name=\"turbulence\" value=\"true\"' && alive"; snap turbOn
more; tap moreClose && sleep 1; check "More Close: the sheet hides" "! isvis more && isvis boarding"; snap moreClose
for m in "moreSystem|System opens|started 'cmp=$APP/.SystemActivity'" "moreApps|the app drawer opens|started 'cmp=$APP/.AppsActivity'" \
         "moreParked|the Parked car sheet|title 'Parked car'" "moreCinema|YouTube opens (parked)|started 'com.google.android.youtube'"; do
  IFS='|' read -r id what expr <<< "$m"; more
  if tap $id; then waitfor 6 "$expr"; check "More ${id#more}: $what, the sheet hides" "$expr && ! isvis more && alive"; else check "More ${id#more} (not visible)" false; fi; snap $id
done
# CarPlay takes the player's only Wi-Fi radio: online, a tap shows a warning with Open CarPlay; with no phone link app, a line.
# It must never start here (Close only, never button1). Android Auto (gearhead) is installed but its label matches no PHONE_LINK word.
more; N=$(mark)
# Only starts made by Aqua One count: another app's own prompt (YouTube's update screen after More Cinema) is not ours.
AUID=$($A shell cmd package list packages -U "$APP" | sed -n "s/^package:$APP uid://p" | tr -d '\r')
if tap moreCarPlay; then sleep 3
  f0=$fail
  check "More CarPlay: resolves only (the warning sheet, or no phone link app), nothing outside Aqua One started" \
    "! $A logcat -d | grep 'START u0' | grep -E \"from uid $AUID([^0-9]|\\$)\" | grep -qv 'cmp=$APP/' && { title CarPlay || say | grep -q \"can't find a phone link app\"; } && alive"
  [ "$fail" = "$f0" ] || { echo "  starts:"; $A logcat -d | grep 'START u0' | sed 's/^/    /'; echo "  said:"; say | sed 's/^/    /'; } # a failure shows why
else check "More CarPlay (not visible)" false; fi; snap moreCarPlay

echo "== Apps"
ctl "app Navigate: the Navigate list" appNav "title Navigate"
ctl "app Telegram: the Telegram sheet" appTelegram "title Telegram"
ctl "app Trips: the Trips sheet" appTrips "title Trips"
ctl "app Fuel: the Fuel sheet" appFuel "title Fuel"
ctl "app Reminders: the Reminders sheet" appRemind "title Reminders"
ctl "app Cinema: YouTube opens (parked)" appCinema "started 'com.google.android.youtube'"
reset
for t in "appMusic|com.imotor.btmusic com.imotor.music" "appRadio|com.imotor.fmam" "appPhone|com.imotor.contacts"; do
  IFS='|' read -r id pk <<< "$t"; has=0; for p in $pk; do $A shell pm path $p >/dev/null 2>&1 && has=1; done
  if [ $has = 0 ]; then check "${id}: hidden, as none of its player apps ($pk) is installed" "[ \"\$(vis $id)\" = G ]"; untested "$id tap: the player's own app, not on the emulator"
  else ctl "$id: its player app opens" $id "started '$(echo $pk | cut -d' ' -f1)'"; fi
done

echo "== Media"
reset; if tap playPause; then sleep 2; untested "media play/pause: tapped, app alive=$(alive && echo yes || echo no); no media session on the emulator to act on"; else check "media play/pause (not visible)" false; fi; snap playPause
untested "media previous: there is no previous control in activity_main.xml (voice 'previous' only, SPEC › Voice)"

echo "== Boarding"
ctl "boarding pass with no flight: asks for a destination" pass "title 'Boarding pass'"
ctl "dest chip Home: the briefing for Home, the snap has d Home at once, the announcement shows" destHome \
  "say | grep -qE \"(cleared for Home|Flight time to Home)\" && logq \$MARK 'any(x.get(\"d\") == \"Home\" for x in S)' && isvis announce"
tap annSkip && sleep 1; check "announcement Skip: the overlay hides" "! isvis announce && alive"; snap annSkip
ctl "dest chip Office: the briefing for Office, the snap has d Office" destOffice \
  "say | grep -qE \"(cleared for Office|Flight time to Office)\" && logq \$MARK 'any(x.get(\"d\") == \"Office\" for x in S)' && isvis announce"
$A logcat -c; tap annGo && waitfor 6 "started 'google.navigation:q=6.91'"
check "announcement Cleared for take-off: Google Maps directions to Office, the overlay hides" "started 'google.navigation:q=6.91' && ! isvis announce && alive"; snap annGo
reset; inject "{\"t\":\"next\",\"place\":\"Gym\",\"lat\":6.85123,\"lon\":79.86543,\"at\":$(( $(date +%s) + 3600 ))000}"; sleep 3
ctl "ETA ring (a calendar stop from the Pixel): the briefing for Gym, the snap has d Gym" etaRing \
  "say | grep -qE \"(cleared for Gym|Flight time to Gym)\" && logq \$MARK 'any(x.get(\"d\") == \"Gym\" for x in S)'"
ctl "boarding pass with a flight: the briefing again" pass "say | grep -qE \"(cleared for Gym|Flight time to Gym)\" && isvis announce"
ctl "announcement switch: off, saved" annSwitch "prefs | grep -q 'name=\"announce\" value=\"false\"'"
ctl "announcement switch off: a chip briefs with no overlay" destHome "say | grep -qE \"(cleared for Home|Flight time to Home)\" && ! isvis announce"
ctl "announcement switch: back on, saved" annSwitch "prefs | grep -q 'name=\"announce\" value=\"true\"'"

echo "== Live map"
ctl "map card tap: full screen" mapBox "isvis mapFullUi"
ctl "map open button: full screen" mapOpen "isvis mapFullUi"
tap mapBack && sleep 1; check "map Back: the card again" "! isvis mapFullUi && isvis boarding && alive"; snap mapBack
reset; tap mapOpen >/dev/null; sleep 1.5; T0=$(region_of mapType)
tap mapType && sleep 1.5; T1=$(region_of mapType); check "map type: the label changes (Road, Satellite)" "[ '$T0' != '$T1' ] && alive"; snap mapType1
tap mapType && sleep 1.5; check "map type: and back" "[ \"\$(region_of mapType)\" = '$T0' ] && alive"; snap mapType2
for z in mapZoomIn mapZoomOut; do
  if tap $z; then sleep 1; untested "$z: tapped, full screen still up=$(isvis mapFullUi && echo yes || echo no), app alive=$(alive && echo yes || echo no); the zoom can't be seen with no tiles (Maps SDK: Authorization failure for the debug SHA-1)"; else check "$z (not visible)" false; fi; snap $z
done
# Re-centre, seen through the card's Re-centre button: it shows while a drag holds the camera, and hides once following again.
reset; drag mapBox; sleep 1.5; check "map card drag: Re-centre shows (the camera is held)" "isvis mapRecentre"; snap mapDrag
tap mapRecentre && sleep 1.5; check "map card Re-centre: hides, following again" "! isvis mapRecentre && alive"; snap mapRecentre
drag mapBox; sleep 1.5; tap mapCentre && sleep 1.5; check "map card centre button: following again after a drag" "! isvis mapRecentre && alive"; snap mapCentre
tap mapOpen >/dev/null; sleep 1.5; drag mapBox; sleep 1; tap mapBack >/dev/null; sleep 1.5
check "map full screen drag, then Back: the card's Re-centre shows (the drag held the camera)" "isvis mapRecentre"; snap mapFullDrag
tap mapRecentre >/dev/null; sleep 1; tap mapOpen >/dev/null; sleep 1.5; drag mapBox; sleep 1; tap mapCentreFull && sleep 1; tap mapBack >/dev/null; sleep 1.5
check "map full screen Re-centre: following again after a drag (the card shows no Re-centre)" "! isvis mapFullUi && ! isvis mapRecentre && alive"; snap mapCentreFull
# The destination sheet (flight set) and the long-press pin (parked).
reset; tap destOffice >/dev/null; sleep 2; reset; tap mapOpen >/dev/null; sleep 1.5; $A logcat -c
check "map sheet: shows with a flight" "isvis mapSheet"
tap mapGo && waitfor 6 "started 'google.navigation:q=6.91'"; check "map sheet Go: Google Maps directions to Office" "started 'google.navigation:q=6.91' && alive"; snap mapGo
reset; tap mapOpen >/dev/null; sleep 1.5; N=$(mark)
tap mapClear && sleep 2; check "map sheet Clear: the flight goes (sheet hides, the snap has no d)" "! isvis mapSheet && logq $N 'S and S[-1].get(\"d\") in (None, \"\")' && alive"; snap mapClear
reset; tap mapOpen >/dev/null; sleep 1.5; tap mapBox long; sleep 1.5
check "map long-press (parked): the pin sheet" "isvis pinSheet"; snap pin
tap pinSave && sleep 1.5; check "pin Save place: the naming dialog" "title 'Save this place'"; snap pinSave
$A shell input keyevent BACK; sleep 0.5; $A shell input keyevent BACK; sleep 0.7
isvis pinSheet || { tap mapBox long; sleep 1.5; }; N=$(mark); $A logcat -c
tap pinGo && waitfor 6 "started 'google.navigation:q='"
check "pin Go here: Google Maps directions, the snap has d Dropped pin" "started 'google.navigation:q=' && logq $N 'any(x.get(\"d\") == \"Dropped pin\" for x in S)' && alive"; snap pinGo

echo "== Crash Cancel"
# The countdown changes every second: its visibility comes from dumpsys (tree), never uiautomator.
reset; N=$(mark); inject '{"t":"crash","g":5.2,"kmh":46}'; waitfor 6 "isvis crash"
check "crash: the countdown shows" "isvis crash"; snap crash
tap crashCancel && sleep 2
check "crash Cancel: hides, crash_cancel to the Pixel, said" "! isvis crash && logq $N 'any(o.get(\"t\") == \"crash_cancel\" for o in R)' && say | grep -q 'Cancelled. Glad you' && alive"; snap crashCancel

echo "== Connect the Pixel"
# Shows when paired, the link down and 20 s since start: the Pixel goes away first.
reset; pkill -f fake_pixel.py; waitfor 60 "isvis connectPixel"
check "Connect the Pixel card: shows with the link down" "isvis connectPixel"; snap connectPixelShown
$A logcat -c; tap connectPixel && waitfor 6 "started 'android.settings.panel.action.WIFI'"
check "Connect the Pixel: the Wi-Fi panel opens" "started 'android.settings.panel.action.WIFI' && alive"; snap connectPixel
reset; $A shell cmd location set-location-enabled true

# ---- The Link app on the real Pixel (PIXEL=1 only; adb -d, the USB device). The car (player) must be linked to it.
# Its views are built in code with no resource ids: found by text. Settings is FLAG_SECURE, so it isn't screenshotted.
if [ "${PIXEL:-}" = 1 ]; then
  echo "== Link app (Pixel)"
  PA() { env -u ANDROID_SERIAL "$A" -d "$@"; }
  pdump() { PA shell rm -f /sdcard/ui.xml; PA shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; PUI=$(PA shell cat /sdcard/ui.xml 2>/dev/null); }
  ptap() { pdump; local b; b=$(grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" <<< "$PUI" | head -1 | grep -o 'bounds=.*' | grep -oE '[0-9]+' | tr '\n' ' ')
    [ -n "$b" ] || { echo "  '$1' not on screen"; return 1; }; set -- $b; PA shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
  pshot() { PA exec-out screencap -p > "$OUT/pixel-$1.png"; }
  pfront() { PA shell am start -n com.iamuvin.copilot.link/.MainActivity >/dev/null; sleep 1; ptap Drive >/dev/null; sleep 1; PA logcat -c; }
  # A one-tap act: the line under Talk shows the car's acted answer (or a refusal) within 6 s; never "Not linked".
  pact() { pfront; pdump; local before="$PUI"; if ptap "$1"; then sleep 4; pdump
      check "Pixel $1: the car answered under Talk" "[ \"\$PUI\" != \"\$before\" ] && ! grep -q 'Not linked to the car' <<< \"\$PUI\""
    else check "Pixel $1 (not on screen)" false; fi; pshot "$1"; }
  for b in Home Briefing Status; do pact "$b"; done
  pfront; ptap "Mute Captain" && sleep 4; pdump; check "Pixel Mute Captain: the label turns to Unmute Captain (snap mu)" "grep -q 'text=\"Unmute Captain\"' <<< \"\$PUI\""; pshot mute
  ptap "Unmute Captain" && sleep 4; pdump; check "Pixel Unmute Captain: back to Mute Captain" "grep -q 'text=\"Mute Captain\"' <<< \"\$PUI\""; pshot unmute
  pfront; ptap "Talk to Captain" && sleep 1; pdump; check "Pixel Talk to Captain: Listening…" "grep -q 'Listening…' <<< \"\$PUI\""; pshot talk; sleep 8
  pfront; ptap Search && sleep 1.5; pdump; check "Pixel Search (parked): the Map tab with the search field" "grep -q 'Search a place' <<< \"\$PUI\""; pshot search
  pfront; ptap Cinema && sleep 1.5; pdump; check "Pixel Cinema (parked): the Cinema in the car dialog" "grep -q 'Cinema in the car' <<< \"\$PUI\""; pshot cinema; PA shell input keyevent BACK
  pfront; ptap Spin && sleep 4; pdump; check "Pixel Spin (parked): the car answered" "! grep -q 'Not linked to the car' <<< \"\$PUI\""; pshot spin
  pfront; ptap "Walk to car" && sleep 3; check "Pixel Walk to car: Google Maps walking directions" "PA logcat -d | grep 'START u0' | grep -q 'mode=w'"; pshot walk
  pfront; for t in Map Car Settings Drive; do ptap $t && sleep 1.5; pdump; check "Pixel tab $t: shows" "grep -q 'com.iamuvin.copilot.link' <<< \"\$PUI\""; [ $t = Settings ] || pshot "tab-$t"; done
  PA shell am force-stop com.google.android.apps.maps
fi

echo "== $pass passed, $fail failed, $skip not testable here (screenshots: $OUT)"
[ -n "$FAILS" ] && printf "Failed:$FAILS\n"
[ -n "$SKIPS" ] && printf "Not testable on the emulator:$SKIPS\n"
[ $fail -eq 0 ]
