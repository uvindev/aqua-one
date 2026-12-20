#!/usr/bin/env bash
# Build, sign and publish a release on GitHub (uvindev/aqua-one). The player downloads from
# https://uvindev.github.io/aqua-one and updates itself from releases/latest.
# Needs in ~/.gradle/gradle.properties: AQUA_STORE_FILE, AQUA_STORE_PASSWORD, AQUA_KEY_ALIAS, AQUA_KEY_PASSWORD.
# Bump versionCode and versionName in app/build.gradle.kts first.
# Usage: tools/release.sh "release notes"
set -euo pipefail
cd "$(dirname "$0")/.."
notes="${1:-}"
# The tag must name the commit that was built: committed, and pushed so GitHub can tag it.
[ -z "$(git status --porcelain)" ] || { echo "uncommitted changes: commit first"; exit 1; }
git fetch -q && [ "$(git rev-parse HEAD)" = "$(git rev-parse @{u})" ] || { echo "HEAD isn't pushed: push first"; exit 1; }
studio_jdk="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
[ -z "${JAVA_HOME:-}" ] && [ -d "$studio_jdk" ] && export JAVA_HOME="$studio_jdk"
# Offline voice needs the speech model in assets (kept out of git): a release without it has no voice.
[ -f app/src/main/assets/model-en-us/uuid ] || { echo "speech model missing: run tools/vosk/fetch.sh"; exit 1; }
./gradlew -q assembleRelease
(cd link && ./gradlew -q assembleRelease)  # the Pixel's Link app ships with every release
apk=app/build/outputs/apk/release/app-release.apk
link_apk=link/app/build/outputs/apk/release/app-release.apk  # only a signed build gets this name
[[ -f "$apk" ]] || { echo "no signed APK: check the AQUA_* signing properties"; exit 1; }
# The security gate (gitleaks on the APK, MobSF against the triage file) passes on this exact APK before it goes public.
bash .claude/verify.sh
[ "$(cat app/build/mobsf/sha 2>/dev/null)" = "$(shasum -a 256 "$apk" | cut -d' ' -f1)" ] || { echo "MobSF hasn't scanned this APK: start OrbStack and rerun"; exit 1; }
[[ -f "$link_apk" ]] || { echo "no signed Link APK: check the AQUA_* signing properties"; exit 1; }
[ "$(cat link/app/build/mobsf/sha 2>/dev/null)" = "$(shasum -a 256 "$link_apk" | cut -d' ' -f1)" ] || { echo "MobSF hasn't scanned the Link APK: start OrbStack and rerun"; exit 1; }
code=$(sed -nE 's/.*versionCode = ([0-9]+).*/\1/p' app/build.gradle.kts)
name=$(sed -nE 's/.*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts)
gh release view "v$name" >/dev/null 2>&1 && { echo "v$name already released: bump the version"; exit 1; }
out=app/build/release; rm -rf "$out"; mkdir -p "$out"
cp "$apk" "$out/aqua-one.apk"            # stable name for the download page
cp "$apk" "$out/aqua-one-$code.apk"      # versioned name for the in-app updater
cp "$link_apk" "$out/aqua-one-link.apk"  # the Pixel app, installed over USB
# R8 maps, to read a minified stack trace from the field (the source is public, so the maps are too).
cp app/build/outputs/mapping/release/mapping.txt "$out/aqua-one-mapping.txt"
cp link/app/build/outputs/mapping/release/mapping.txt "$out/aqua-one-link-mapping.txt"
sha=$(shasum -a 256 "$apk" | cut -d' ' -f1)
link_sha=$(shasum -a 256 "$link_apk" | cut -d' ' -f1)
python3 -c 'import json,sys; print(json.dumps({"versionCode":int(sys.argv[1]),"versionName":sys.argv[2],"sha256":sys.argv[3],"notes":sys.argv[4]}))' \
  "$code" "$name" "$sha" "$notes" > "$out/version.json"
# The Maps key's Android restriction needs the Link package with this certificate SHA-1 (public, not a secret).
"${ANDROID_HOME:-$HOME/.cache/byd-toolchain/android-sdk}"/build-tools/37.0.0/apksigner verify --print-certs "$link_apk" | grep -i 'SHA-1'
gh release create "v$name" "$out/aqua-one.apk" "$out/aqua-one-$code.apk" "$out/aqua-one-link.apk" "$out/version.json" \
  "$out/aqua-one-mapping.txt" "$out/aqua-one-link-mapping.txt" --target "$(git rev-parse HEAD)" \
  --title "Aqua One $name" --notes "${notes:-Aqua One $name}

aqua-one-link.apk (Pixel) SHA-256 $link_sha" --latest
echo "released $name ($code) sha256 $sha; Link sha256 $link_sha"
