#!/usr/bin/env bash
# Defines "done" for this repo. The Claude Stop hook and CI both run it.
# Exit non-zero on any failure. Keep it fast; edit freely.
set -euo pipefail
cd "$(dirname "$0")/.."
# Any JDK 17+ works; fall back to Android Studio's bundled one on a Mac.
studio_jdk="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
[ -z "${JAVA_HOME:-}" ] && [ -d "$studio_jdk" ] && export JAVA_HOME="$studio_jdk"
out=$(./gradlew assembleDebug lintDebug --console=plain 2>&1) || { echo "$out" | tail -40; exit 1; }
# CLAUDE.md: no compiler warnings introduced.
if echo "$out" | grep -E '^w: ' ; then echo "verify: Kotlin warnings above"; exit 1; fi
echo "verify: ok"
