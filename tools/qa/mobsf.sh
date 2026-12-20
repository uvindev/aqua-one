#!/usr/bin/env bash
# Static security scan of an APK with MobSF in Docker. Writes <outdir>/report.json (the full report;
# its "appsec" section is the scorecard: score, high and warning findings). verify.sh runs it when the
# release APK changes; the first run pulls a large image.
# Usage: tools/qa/mobsf.sh app.apk outdir
set -euo pipefail
apk=$1 out=$2
docker=$(command -v docker || echo /usr/local/bin/docker)
mkdir -p "$out"
key=$(python3 -c 'import secrets; print(secrets.token_hex(32))')  # never printed
name=aqua-mobsf-$$
# Pinned to the scanned version (v4.7.2) so a report-schema change comes with a deliberate bump.
image=opensecurity/mobile-security-framework-mobsf@sha256:03343c048aa9991b264ecb6ebe702ef3fece00f17a080001e4371639947cc1c0
"$docker" run -d --rm --name "$name" -p 127.0.0.1::8000 -e MOBSF_API_KEY="$key" \
  "$image" >/dev/null
trap '"$docker" stop "$name" >/dev/null 2>&1 || true' EXIT
url="http://$("$docker" port "$name" 8000/tcp | head -1)"
for _ in $(seq 90); do curl -s -o /dev/null "$url/api_docs" && break; sleep 2; done
api() { curl -sf --max-time 1800 -H "Authorization: $key" "$url/api/v1/$1" "${@:2}"; }
hash=$(api upload -F "file=@$apk" | python3 -c 'import json,sys; print(json.load(sys.stdin)["hash"])')
api scan --data "hash=$hash" >/dev/null
api report_json --data "hash=$hash" -o "$out/report.json"
echo "mobsf: scanned $apk"
