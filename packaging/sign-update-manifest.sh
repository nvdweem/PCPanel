#!/usr/bin/env bash
# Describes the Windows installer and the AppImages of a build in a manifest and signs it, so their self-updates can
# tell our files from anything else that ends up on a GitHub release (WindowsInstallerUpdater, AppImageUpdater,
# UpdateManifest).
#
#   update-manifest.json       version, the release tags it may be published under, and the files' SHA-256 and size. An
#                              AppImage also has the one tag it belongs to: a release's own and its copy for the
#                              snapshot channel share a name.
#   update-manifest.json.sig   the Ed25519 signature over the exact bytes of the manifest, base64
#
# update-notes.py puts both in the release's notes, where the app reads them; they are no downloads of the release.
#
# UPDATE_SIGNING_KEY holds the private key (PEM, PKCS#8, as `openssl genpkey -algorithm ed25519` writes it). Without
# it nothing is written and the script warns: such a release can be downloaded, but no install updates itself to it.
# With REQUIRE_UPDATE_SIGNATURE=true a missing key is an error instead.
# A key that UpdateSource.java does not trust is an error, because every install would refuse the update.
#
# Usage:  bash packaging/sign-update-manifest.sh <directory> <version> <tag> [<snapshot channel tag>]
#         <directory> receives the two files and holds the final PCPanel-<version>-setup.exe and
#         PCPanel-<version>-x86_64.AppImage; with a second tag, snapshot-channel/ in it holds that tag's AppImage.
#         Only files of exactly these names are signed. Needs OpenSSL 3.
set -euo pipefail

dir=${1:?usage: sign-update-manifest.sh <directory> <version> <tag> [<snapshot channel tag>]}
version=${2:?version missing}
shift 2
[ $# -eq 1 ] || [ $# -eq 2 ] || { echo "error: one or two release tags expected" >&2; exit 2; }

here=$(cd "$(dirname "$0")" && pwd)
trusted=${TRUSTED_KEYS_FILE:-$here/../src/main/java/com/getpcpanel/util/version/UpdateSource.java}
manifest=$dir/update-manifest.json

if [ -z "${UPDATE_SIGNING_KEY:-}" ]; then
  if [ "${REQUIRE_UPDATE_SIGNATURE:-false}" = true ]; then
    echo "::error::secrets.UPDATE_SIGNING_KEY is not available; no Windows or AppImage install would update itself to this build." >&2
    exit 1
  fi
  echo "::warning::secrets.UPDATE_SIGNING_KEY is not available; this build has no update manifest, so Windows and AppImage installs will not update themselves to it."
  exit 0
fi

# Nothing in the manifest needs JSON escaping.
plain() {
  case "$1" in
    '' | *[!A-Za-z0-9._-]*) echo "error: '$1' cannot go into the update manifest" >&2; exit 1 ;;
  esac
  printf '"%s"' "$1"
}

umask 077
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/update-signing.XXXXXX")
trap 'rm -rf "$work"' EXIT
printf '%s\n' "$UPDATE_SIGNING_KEY" > "$work/key.pem"
unset UPDATE_SIGNING_KEY

openssl pkey -in "$work/key.pem" -pubout -outform DER -out "$work/public.der"
public=$(openssl base64 -A -in "$work/public.der")
if ! grep -qF "\"$public\"" "$trusted"; then
  echo "::error::UPDATE_SIGNING_KEY belongs to the public key $public, which UpdateSource.TRUSTED_KEYS does not list." >&2
  exit 1
fi

json_version=$(plain "$version")
tags=
for tag in "$@"; do
  name=$(plain "$tag")
  tags="${tags:+$tags, }$name"
done
files=
# add <file> [<the only tag it belongs to>]
add() {
  local name sha256 size tag=
  [ -f "$1" ] || { echo "error: $1 is missing" >&2; exit 1; }
  name=$(plain "$(basename "$1")")
  if [ $# -gt 1 ]; then tag=", \"tag\": $(plain "$2")"; fi
  sha256=$(openssl dgst -sha256 -r "$1" | cut -c1-64)
  size=$(wc -c < "$1" | tr -d ' ')
  files="${files:+$files,
}    {\"name\": $name, \"sha256\": \"$sha256\", \"size\": $size$tag}"
}
add "$dir/PCPanel-$version-setup.exe"
add "$dir/PCPanel-$version-x86_64.AppImage" "$1"
if [ $# -eq 2 ]; then add "$dir/snapshot-channel/PCPanel-$version-x86_64.AppImage" "$2"; fi

printf '{\n  "version": %s,\n  "tags": [%s],\n  "files": [\n%s\n  ]\n}\n' "$json_version" "$tags" "$files" > "$work/manifest.json"
openssl pkeyutl -sign -rawin -inkey "$work/key.pem" -in "$work/manifest.json" -out "$work/signature"
openssl pkeyutl -verify -rawin -pubin -keyform DER -inkey "$work/public.der" -in "$work/manifest.json" -sigfile "$work/signature"

cat "$work/manifest.json" > "$manifest"
openssl base64 -A -in "$work/signature" > "$manifest.sig"
echo "Signed $manifest:"
cat "$manifest"
