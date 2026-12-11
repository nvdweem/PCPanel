#!/usr/bin/env bash
# Endorse a new update key with a trusted one, so installs that only trust the old key accept releases
# signed with the new one. Appends the endorsement to endorsements.json (or the file given third), which
# CI copies into every release's manifest. See README.md next to this script.
#
# Usage:  bash packaging/update-keys/endorse.sh <trusted private key> <new private or public key> [endorsements.json]
set -euo pipefail
old="${1:?usage: $0 <trusted private key> <new key> [endorsements.json]}"
new="${2:?usage: $0 <trusted private key> <new key> [endorsements.json]}"
file="${3:-$(dirname "$0")/endorsements.json}"

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
# The new key may be given as its private or its public PEM.
if grep -q "PUBLIC KEY" "$new"; then
    openssl pkey -pubin -in "$new" -pubout -outform DER > "$work/new.der"
else
    openssl pkey -in "$new" -pubout -outform DER > "$work/new.der"
fi
openssl pkey -in "$old" -pubout -outform DER > "$work/old.der"
new_id=$(openssl dgst -sha256 -r "$work/new.der" | cut -d' ' -f1)
old_id=$(openssl dgst -sha256 -r "$work/old.der" | cut -d' ' -f1)

printf 'PCPanel update key endorsement v1\n%s' "$new_id" > "$work/message"
openssl pkeyutl -sign -rawin -inkey "$old" -in "$work/message" -out "$work/sig"

[ -s "$file" ] || echo '[]' > "$file"
jq --arg key "$(openssl base64 -A -in "$work/new.der")" --arg by "$(openssl base64 -A -in "$work/old.der")" \
    --arg sig "$(openssl base64 -A -in "$work/sig")" \
    '. + [{key: $key, endorsedBy: $by, signature: $sig}]' "$file" > "$work/out.json"
mv "$work/out.json" "$file"
echo "Endorsed $new_id with $old_id in $file"
