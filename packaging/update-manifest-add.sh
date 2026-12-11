#!/usr/bin/env bash
# Add files to a release's signed update manifest and sign it again, for an asset attached after the release was
# published (rebuild-macos-dmg.yml). Refuses unless the existing manifest is signed by the key in
# UPDATE_SIGNING_KEY, so nothing it lists is taken on trust. The result goes to stdout.
#
# Usage:  UPDATE_SIGNING_KEY="$(cat key.pem)" bash packaging/update-manifest-add.sh <pcpanel-update.json> <file>...
set -euo pipefail

if [ $# -lt 2 ]; then
    echo "usage: $0 <pcpanel-update.json> <file>..." >&2
    exit 2
fi
envelope="$1"; shift
if [ -z "${UPDATE_SIGNING_KEY:-}" ]; then
    echo "UPDATE_SIGNING_KEY is not set" >&2
    exit 1
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
umask 077
printf '%s\n' "$UPDATE_SIGNING_KEY" > "$work/key.pem"
openssl pkey -in "$work/key.pem" -pubout -out "$work/pub.pem"
key=$(openssl pkey -in "$work/key.pem" -pubout -outform DER | openssl base64 -A)

jq -r .payload "$envelope" | openssl base64 -d -A > "$work/payload.json"
sig=$(jq -r --arg key "$key" '[.signatures[] | select(.key == $key) | .signature][0] // empty' "$envelope")
if [ -z "$sig" ]; then
    echo "$envelope is not signed by this key" >&2
    exit 1
fi
printf '%s' "$sig" | openssl base64 -d -A > "$work/old.sig"
if ! openssl pkeyutl -verify -pubin -inkey "$work/pub.pem" -rawin -in "$work/payload.json" -sigfile "$work/old.sig" >/dev/null; then
    echo "$envelope does not verify" >&2
    exit 1
fi

payload=$(cat "$work/payload.json")
for path in "$@"; do
    sum=$(openssl dgst -sha256 -r "$path" | cut -d' ' -f1)
    payload=$(jq -c --arg n "$(basename "$path")" --arg s "$sum" '.files += {($n): $s}' <<< "$payload")
done
printf '%s' "$payload" > "$work/payload.json"
openssl pkeyutl -sign -rawin -inkey "$work/key.pem" -in "$work/payload.json" -out "$work/payload.sig"

jq --arg payload "$(openssl base64 -A -in "$work/payload.json")" \
    --arg key "$key" --arg sig "$(openssl base64 -A -in "$work/payload.sig")" \
    '.payload = $payload | .signatures = [{key: $key, signature: $sig}]' "$envelope"
