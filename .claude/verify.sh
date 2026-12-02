#!/usr/bin/env bash
# Defines "done" for this repo. The Claude Stop hook and CI both run it.
# Exit non-zero on any failure. Keep it fast; edit freely.
set -euo pipefail
cd "$(dirname "$0")/.."
# Any JDK 17+ works; fall back to Android Studio's bundled one on a Mac.
studio_jdk="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
[ -z "${JAVA_HOME:-}" ] && [ -d "$studio_jdk" ] && export JAVA_HOME="$studio_jdk"
out=$(./gradlew assembleDebug lintDebug testDebugUnitTest --console=plain 2>&1) || { echo "$out" | tail -40; exit 1; }
# CLAUDE.md: no compiler warnings introduced.
if echo "$out" | grep -E '^w: ' ; then echo "verify: Kotlin warnings above"; exit 1; fi
# No secrets: a Telegram bot token or a Google API key in any repo file (tracked or new, not ignored),
# and no bot token in any built APK. The restricted Maps key inside the APK is expected (ARCHITECTURE.md › Map).
tok='[0-9]{8,10}:[A-Za-z0-9_-]{35}'
if git grep -I -n -E --untracked -e "$tok" -e 'AIza[0-9A-Za-z_-]{35}' -- . ; then echo "verify: secret pattern in the repo (above)"; exit 1; fi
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
# The Mini App ships with the car: every snapshot field must be rendered on gh-pages.
python3 tools/qa/snapshot_keys.py
echo "verify: ok"
