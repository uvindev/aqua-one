#!/usr/bin/env bash
# Build, sign, write version.json and upload to car.uvin.dev (ARCHITECTURE.md › Release server).
# Needs in ~/.gradle/gradle.properties: AQUA_STORE_FILE, AQUA_STORE_PASSWORD, AQUA_KEY_ALIAS, AQUA_KEY_PASSWORD.
# Usage: THINKPAD=iamuvin@<thinkpad-ip> tools/release.sh "release notes"
set -euo pipefail
cd "$(dirname "$0")/.."
: "${THINKPAD:?set THINKPAD=user@host}"
notes="${1:-}"
./gradlew -q assembleRelease
apk=app/build/outputs/apk/release/app-release.apk
[[ -f "$apk" ]] || { echo "no signed APK: check the AQUA_* signing properties"; exit 1; }
code=$(sed -nE 's/.*versionCode = ([0-9]+).*/\1/p' app/build.gradle.kts)
name=$(sed -nE 's/.*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts)
sha=$(shasum -a 256 "$apk" | cut -d' ' -f1)
python3 -c 'import json,sys; print(json.dumps({"versionCode":int(sys.argv[1]),"versionName":sys.argv[2],"sha256":sys.argv[3],"notes":sys.argv[4]}))' \
  "$code" "$name" "$sha" "$notes" > app/build/version.json
dest=/srv/storage/apps/car/public
scp "$apk" "$THINKPAD:$dest/aqua-one-$code.apk"
scp app/build/version.json "$THINKPAD:$dest/version.json.new"
# Versioned APK for the in-app updater (no stale CDN copy can match a new version), aqua-one.apk for
# the download page. APK first, then version.json, so a player never sees a version without its file.
ssh "$THINKPAD" "cp $dest/aqua-one-$code.apk $dest/aqua-one.apk && mv $dest/version.json.new $dest/version.json"
echo "released $name ($code) sha256 $sha"
