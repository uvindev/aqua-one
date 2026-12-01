#!/usr/bin/env bash
# Car stage frames: Nano Banana PNGs -> 960 px WebP in app/src/main/assets/car/.
# Usage: tools/spin/prepare.sh <folder with car_000.png … car_315.png and car_XXX_lights.png>
# 960 px is what CarStage decodes to anyway; WebP keeps the APK small and strips metadata.
set -euo pipefail
src="${1:?folder with car_*.png}"
out="$(cd "$(dirname "$0")/../.." && pwd)/app/src/main/assets/car"
mkdir -p "$out"
n=0
for f in "$src"/car_*.png; do
  name="$(basename "$f" .png)"
  [[ "$name" =~ ^car_(000|045|090|135|180|225|270|315)(_lights)?$ ]] || { echo "skip $name (not car_000…car_315[_lights])"; continue; }
  cwebp -quiet -q 85 -resize 960 0 -metadata none "$f" -o "$out/$name.webp"
  echo "$name.webp  $(( $(stat -f%z "$out/$name.webp") / 1024 )) KB"
  n=$((n+1))
done
echo "$n frames in $out"
