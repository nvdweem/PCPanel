#!/usr/bin/env bash
# Generate a new Ed25519 update key: the private key goes to <file> (keep it secret, offline), and the
# key id to pin in UpdateSource.UPDATE_KEYS is printed. See README.md next to this script.
#
# Usage:  bash packaging/update-keys/new-key.sh <private key file>
set -euo pipefail
out="${1:?usage: $0 <private key file>}"
if [ -e "$out" ]; then
    echo "$out already exists; refusing to overwrite a key" >&2
    exit 1
fi
umask 077
openssl genpkey -algorithm ed25519 -out "$out"
id=$(openssl pkey -in "$out" -pubout -outform DER | openssl dgst -sha256 -r | cut -d' ' -f1)
echo "Private key written to $out"
echo "Key id (pin in UpdateSource.UPDATE_KEYS): $id"
