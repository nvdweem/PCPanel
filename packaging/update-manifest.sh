#!/usr/bin/env bash
# Write the signed update manifest (pcpanel-update.json) of one GitHub release to stdout.
#
# The self-updaters install only what this manifest lists: the SHA-256 of every release asset, and the
# OSTree commit each Flatpak branch was published at. It is tied to one repository and tag, and signed with
# the project's Ed25519 update key (see packaging/update-keys/README.md); the app verifies it with
# com.getpcpanel.util.version.UpdateSignatures.
#
# Usage:  UPDATE_SIGNING_KEY="$(cat key.pem)" bash packaging/update-manifest.sh \
#             <owner/repo> <tag> <version> <asset dir> [<flatpak branch>=<commit> ...]
#
# Every regular file directly in <asset dir> is listed, except a previous pcpanel-update.json.
# UPDATE_ENDORSEMENTS names the endorsement file copied into the envelope
# (default: packaging/update-keys/endorsements.json next to this script).
set -euo pipefail

if [ $# -lt 4 ]; then
    echo "usage: $0 <owner/repo> <tag> <version> <asset dir> [<flatpak branch>=<commit> ...]" >&2
    exit 2
fi
repo="$1"; tag="$2"; version="$3"; dir="$4"; shift 4
endorsements="${UPDATE_ENDORSEMENTS:-$(dirname "$0")/update-keys/endorsements.json}"

if [ -z "${UPDATE_SIGNING_KEY:-}" ]; then
    echo "UPDATE_SIGNING_KEY is not set" >&2
    exit 1
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
umask 077
printf '%s\n' "$UPDATE_SIGNING_KEY" > "$work/key.pem"

files='{}'
for path in "$dir"/*; do
    name=$(basename "$path")
    [ -f "$path" ] && [ "$name" != "pcpanel-update.json" ] || continue
    sum=$(openssl dgst -sha256 -r "$path" | cut -d' ' -f1)
    files=$(jq -c --arg n "$name" --arg s "$sum" '. + {($n): $s}' <<< "$files")
done

flatpak='{}'
for pair in "$@"; do
    branch="${pair%%=*}"; commit="${pair#*=}"
    if ! [[ "$commit" =~ ^[0-9a-f]{64}$ ]]; then
        echo "not an OSTree commit for $branch: $commit" >&2
        exit 1
    fi
    flatpak=$(jq -c --arg b "$branch" --arg c "$commit" '. + {($b): $c}' <<< "$flatpak")
done

jq -cn --arg repo "$repo" --arg tag "$tag" --arg version "$version" \
    --argjson files "$files" --argjson flatpak "$flatpak" \
    '{format: 1, repository: $repo, tag: $tag, version: $version, files: $files, flatpak: $flatpak}' \
    | tr -d '\n' > "$work/payload.json"

openssl pkeyutl -sign -rawin -inkey "$work/key.pem" -in "$work/payload.json" -out "$work/payload.sig"
key=$(openssl pkey -in "$work/key.pem" -pubout -outform DER | openssl base64 -A)

jq -n --arg payload "$(openssl base64 -A -in "$work/payload.json")" \
    --arg key "$key" --arg sig "$(openssl base64 -A -in "$work/payload.sig")" \
    --slurpfile endorsements "$endorsements" \
    '{payload: $payload, signatures: [{key: $key, signature: $sig}], endorsements: $endorsements[0]}'
