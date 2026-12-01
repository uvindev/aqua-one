#!/usr/bin/env bash
# Offline speech model for Ears.kt: vosk-model-small-en-us-0.15 (Apache 2.0, Alpha Cephei) into
# app/src/main/assets/model-en-us/. Kept out of git (68 MB); run once per checkout, release.sh checks it.
set -euo pipefail
name=vosk-model-small-en-us-0.15
sha=30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498
out="$(cd "$(dirname "$0")/../.." && pwd)/app/src/main/assets/model-en-us"
[ -f "$out/uuid" ] && { echo "model present: $out"; exit 0; }
tmp=$(mktemp -d)
curl -fL --max-time 600 -o "$tmp/m.zip" "https://alphacephei.com/vosk/models/$name.zip"
echo "$sha  $tmp/m.zip" | shasum -a 256 -c -
unzip -q "$tmp/m.zip" -d "$tmp"
rm -rf "$out"; mkdir -p "$out"
cp -R "$tmp/$name/am" "$tmp/$name/conf" "$tmp/$name/graph" "$tmp/$name/ivector" "$out/"
echo "$name" > "$out/uuid"   # StorageService.unpack re-copies the model only when this changes
rm -rf "$tmp"
echo "model ready: $out ($(du -sh "$out" | cut -f1))"
