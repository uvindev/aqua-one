#!/usr/bin/env bash
# Defines "done" for this repo. The Claude Stop hook runs it. CI (.github/workflows/verify.yml) runs its unit test,
# lint, build and secrets steps on every push; signing, release builds and MobSF need the Mac and run here only.
# Exit non-zero on any failure. Keep it fast; edit freely.
set -euo pipefail
cd "$(dirname "$0")/.."
# Any JDK 17+ works; fall back to Android Studio's bundled one on a Mac.
studio_jdk="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
[ -z "${JAVA_HOME:-}" ] && [ -d "$studio_jdk" ] && export JAVA_HOME="$studio_jdk"
out=$(./gradlew assembleDebug lintDebug testDebugUnitTest --console=plain 2>&1) || { echo "$out" | tail -40; exit 1; }
# The Pixel's Link app is its own build (link/, AGP 9); its output joins the warning check below. Its release
# build (minified, signed when the AQUA_* properties exist) ships with every car release, so it's linted and built too.
out+=$'\n'$(cd link && ./gradlew assembleDebug lintDebug testDebugUnitTest assembleRelease lintRelease --console=plain 2>&1) || { echo "$out" | tail -40; exit 1; }
# CLAUDE.md: no compiler warnings introduced.
if echo "$out" | grep -E '^w: ' ; then echo "verify: Kotlin warnings above"; exit 1; fi
# No secrets: a Telegram bot token or a Google API key in any repo file (tracked or new, not ignored),
# and no bot token in any built APK.
tok='[0-9]{8,10}:[A-Za-z0-9_-]{35}'
if git grep -I -l -E --untracked -e "$tok" -e 'AIza[0-9A-Za-z_-]{35}' -- . ; then echo "verify: secret pattern in the files above (names only: a match is never printed)"; exit 1; fi
# Messages (1.0 Part I) are the most private data in the app: their parser and listener never log, not even in debug.
if grep -nE '\bLog\.[a-z]+\(' link/app/src/main/java/com/iamuvin/copilot/link/Msg.kt link/app/src/main/java/com/iamuvin/copilot/link/MsgListener.kt; then
  echo "verify: a Log call in the message files (above)"; exit 1; fi
# Dex strings are UTF-8; the binary manifest and resources.arsc may be UTF-16, so search both encodings.
python3 - "$tok" app/build/outputs/apk/*/*.apk app/build/release/*.apk <<'PY' || { echo "verify: bot token pattern in an APK"; exit 1; }
import re, sys, zipfile
pat, bad = re.compile(sys.argv[1].encode()), False
for apk in sys.argv[2:]:
    try: z = zipfile.ZipFile(apk)
    except (OSError, zipfile.BadZipFile): continue  # unmatched glob or no APK yet
    for n in z.namelist():
        b = z.read(n)
        views = (b, b.decode("utf-16-le", "ignore").encode(), b[1:].decode("utf-16-le", "ignore").encode())
        if any(pat.search(v) for v in views): print(f"{apk}: {n}"); bad = True
sys.exit(1 if bad else 0)
PY
# gitleaks (default rules, per-line gitleaks:allow honoured) on the working tree, the history (public repo)
# and every built APK. gitleaks skips binary files, so each APK's dex and native-library strings and its
# binary manifest (UTF-16 strings) are written out as text and scanned too.
gl=$(command -v gitleaks || echo /opt/homebrew/bin/gitleaks)
if [ -x "$gl" ]; then
  tmp=$(mktemp -d "${TMPDIR:-/tmp}/verify-apk.XXXXXX"); trap 'rm -rf "$tmp"' EXIT
  mapsk=$(sed -nE 's/^MAPS_SDK_KEY=([A-Za-z0-9_-]+)$/\1/p' "$HOME/.gradle/gradle.properties" 2>/dev/null | tail -1)
  # Gradle copies the same Maps SDK key into ignored build/ output (merged manifests, lint models). The working-tree scan
  # allows exactly that value (the extracted secret, anchored), from a temp config never in the repo. Any other key still
  # fails; this key in a repo file still fails the git grep above; the history scan below has no allowance. Tested
  # 2026-12-22: a different AIza key under build/ is caught, this key is not.
  # Also skipped, by exact path only (Uvin, 2026-12-22): the two MobSF reports, whose dump of native-library strings
  # (MediaPipe and ICU symbols) trips the generic rule. Every other file, the history and both APKs stay fully scanned.
  cfg="$tmp/gitleaks.toml"
  cat > "$cfg" <<'EOF'
[extend]
useDefault = true

[[allowlists]]
description = "MobSF reports (Uvin, 2026-12-22)"
paths = ['''^(\./)?app/build/mobsf/report\.json$''', '''^(\./)?link/app/build/mobsf/report\.json$''']
EOF
  if [ -n "$mapsk" ]; then cat >> "$cfg" <<EOF

[[allowlists]]
description = "Maps SDK key (Uvin, 2026-12-22)"
regexTarget = "secret"
regexes = ['''^$mapsk\$''']
EOF
  fi
  "$gl" dir . -c "$cfg" --redact --no-banner -l warn || { echo "verify: gitleaks finding in the working tree"; exit 1; }
  "$gl" git . --redact --no-banner -l warn || { echo "verify: gitleaks finding in the git history"; exit 1; } # no allowance here
  # The Maps SDK key ships in every release APK's manifest by design (Uvin, 2026-12-22): it is restricted to Maps SDK
  # for Android and our two packages + the release SHA-1. That exact value, read from ~/.gradle/gradle.properties at
  # scan time (never written into the repo), is blanked in the decoded manifest only. Any other AIza key, or this one
  # anywhere else in an APK (dex, resources), still fails.
  for apk in app/build/outputs/apk/*/*.apk link/app/build/outputs/apk/*/*.apk; do
    [ -f "$apk" ] || continue
    rm -rf "$tmp/x"; unzip -qo "$apk" -d "$tmp/x"
    for dex in "$tmp"/x/*.dex; do strings -a -n 8 "$dex" > "$dex.txt"; done
    for so in "$tmp"/x/lib/*/*.so; do [ -f "$so" ] || continue; strings -a -n 8 "$so" > "$so.txt"; done
    MAPSK="$mapsk" python3 -c 'import os, sys; b=open(sys.argv[1],"rb").read(); t=b.decode("utf-16-le","ignore"); k=os.environ.get("MAPSK", "")
t=t.replace(k, "MAPS_SDK_KEY_ALLOWED") if len(k) > 30 else t; open(sys.argv[1]+".txt","w").write(t)' "$tmp/x/AndroidManifest.xml"
    rm -f "$tmp/x/AndroidManifest.xml" # gitleaks would read the raw binary too; the decoded .txt above is what gets scanned
    "$gl" dir "$tmp/x" --redact --no-banner -l warn || { echo "verify: gitleaks finding in $apk"; exit 1; }
  done
else echo "verify: gitleaks not installed, secret scan skipped"; fi
# MobSF on both release APKs: the car's (tools/release.sh builds it) and the Pixel's Link app (built above). A scan
# takes minutes, so it reruns only when an APK's sha256 changes; each cached report is checked on every run against
# tools/qa/mobsf_triage.txt.
docker=$(command -v docker || echo /usr/local/bin/docker)
link_apk=$(ls link/app/build/outputs/apk/release/app-release*.apk 2>/dev/null | head -1)
for pair in "app/build/outputs/apk/release/app-release.apk:app/build/mobsf" "${link_apk:-link/app/build/outputs/apk/release/app-release.apk}:link/app/build/mobsf"; do
  apk=${pair%%:*} mob=${pair##*:}
  if [ ! -f "$apk" ]; then echo "verify: no $apk, MobSF skipped"; continue; fi
  sha=$(shasum -a 256 "$apk" | cut -d' ' -f1)
  if [ "$sha" != "$(cat "$mob/sha" 2>/dev/null)" ]; then
    if [ -x "$docker" ] && "$docker" info >/dev/null 2>&1; then
      tools/qa/mobsf.sh "$apk" "$mob" || { echo "verify: MobSF scan failed for $apk"; exit 1; }
      echo "$sha" > "$mob/sha"
    else echo "verify: docker unavailable, MobSF report is stale or missing for $apk"; fi
  fi
  if [ "$sha" = "$(cat "$mob/sha" 2>/dev/null)" ]; then
    python3 - "$mob/report.json" tools/qa/mobsf_triage.txt "$apk" <<'PY' || { echo "verify: untriaged MobSF high finding in $apk"; exit 1; }
import json, sys
r = json.load(open(sys.argv[1])); card = r["appsec"]
ok = {l.split("|")[0].strip() for l in open(sys.argv[2]) if l.strip() and not l.startswith("#")}
# The scorecard leaves out native-library checks, so those highs are added as "<lib>: <check>".
native = lambda sev: [f"{b['name']}: {k}" for b in r["binary_analysis"] for k, v in b.items()
                     if isinstance(v, dict) and v["severity"] == sev]  # fails closed if MobSF changes the shape
high = [f["title"] for f in card["high"]] + native("high")
new = [t for t in high if t not in ok]
for t in new: print("MobSF high, not in triage:", t)
print(f"verify: MobSF {sys.argv[3]}: score {card.get('security_score')}, high {len(high)} ({len(high) - len(new)} triaged), warning {len(card['warning']) + len(native('warning'))}")
sys.exit(1 if new else 0)
PY
  fi
done
# The Mini App ships with the car: every snapshot field must be rendered on gh-pages.
python3 tools/qa/snapshot_keys.py
echo "verify: ok"
