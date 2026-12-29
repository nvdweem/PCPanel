#!/usr/bin/env bash
# Signs the hosted Flatpak repository and puts the public key in the .flatpakref install files. Flatpak only
# lets a regular user update a system-wide install from a GPG-verified repository.
#
#   sign-repo.sh import <site>        import the signing key and print its fingerprint
#   sign-repo.sh verify <site> <key>  before the build: check that every published commit has a signature of this key
#   sign-repo.sh sign   <site> <key>  after the build: sign the commits it made, then the repository index
#   sign-repo.sh refs   <site> <key>  copy the .flatpakref files into <site>, with the public key in them
#
# FLATPAK_GPG_PRIVATE_KEY holds the armored private key, without a passphrase. GNUPGHOME must be a directory of
# its own, so no other key can be picked. Without a private key, `import` prints nothing and the others leave
# the repository unsigned, which only a build that does not publish may do (PUBLISHES=true refuses it).
#
# <site> comes from the gh-pages branch, which anyone who can push to the repository can change, so nothing found there
# gets our signature: `verify` refuses a commit this key did not sign and writes down the ones it accepted, and
# `sign` only signs what differs from that. A site without any commit (the first publish) has nothing to verify.
set -euo pipefail

command=${1:?usage: sign-repo.sh import|verify|sign|refs <site> [key]}
site=${2:?site directory missing}
key=${3:-}
here=$(cd "$(dirname "$0")" && pwd)
app=com.getpcpanel.PCPanel
published_commits=${GNUPGHOME:-}/published-commits

fingerprint() { awk -F: '$1 == "fpr" { print $10; exit }'; }

case "$command" in
  import)
    : "${GNUPGHOME:?GNUPGHOME must point at a private directory}"
    if [ -z "${FLATPAK_GPG_PRIVATE_KEY:-}" ]; then
      if [ "${PUBLISHES:-false}" = true ]; then
        echo "::error::secrets.FLATPAK_GPG_PRIVATE_KEY is not set; the Flatpak repository cannot be published unsigned." >&2
        exit 1
      fi
      echo "::warning::secrets.FLATPAK_GPG_PRIVATE_KEY is not set; this Flatpak build is unsigned." >&2
      exit 0
    fi
    printf '%s\n' "$FLATPAK_GPG_PRIVATE_KEY" | gpg --batch --quiet --import >&2
    key=$(gpg --batch --with-colons --list-secret-keys | fingerprint)
    [ -n "$key" ] || { echo "::error::FLATPAK_GPG_PRIVATE_KEY holds no private key." >&2; exit 1; }

    # Installs keep the key they were made with, so a different one would cut every one of them off from updates.
    published=$(sed -n 's/^GPGKey=//p' "$site/$app.stable.flatpakref" 2>/dev/null || true)
    if [ "${PUBLISHES:-false}" = true ] && [ -n "$published" ]; then
      expected=$(printf '%s' "$published" | base64 -d | gpg --batch --with-colons --show-keys | fingerprint)
      if [ "$key" != "$expected" ]; then
        echo "::error::FLATPAK_GPG_PRIVATE_KEY is $key, but installs trust $expected." >&2
        exit 1
      fi
    fi
    echo "$key"
    ;;

  verify)
    [ -n "$key" ] || exit 0
    refs=
    if [ -f "$site/repo/config" ]; then refs=$(ostree refs --repo="$site/repo"); fi
    work=$(mktemp -d)
    trap 'rm -rf "$work"' EXIT
    # A pull checks the signature against this key alone and fails without a good one.
    gpg --batch --export "$key" > "$work/key.gpg"
    ostree init --repo="$work/repo" --mode=archive
    ostree remote add --repo="$work/repo" --set=gpg-verify=true --gpg-import="$work/key.gpg" published "file://$(cd "$site" && pwd)/repo" >&2
    : > "$work/commits"
    for ref in $refs; do
      commit=$(ostree rev-parse --repo="$site/repo" "$ref")
      if ! ostree pull --repo="$work/repo" --commit-metadata-only published "$commit" >&2; then
        echo "::error::$ref in the published repository has no valid signature of $key; refusing to build on it." >&2
        exit 1
      fi
      echo "$ref $commit" >> "$work/commits"
    done
    mv "$work/commits" "$published_commits"
    ;;

  sign)
    if [ -z "$key" ]; then
      flatpak build-update-repo --prune "$site/repo"
      exit 0
    fi
    [ -f "$published_commits" ] || { echo "::error::sign-repo.sh verify did not run before the build." >&2; exit 1; }
    refs=$(ostree refs --repo="$site/repo")
    for ref in $refs; do
      commit=$(ostree rev-parse --repo="$site/repo" "$ref")
      if ! grep -qxF "$ref $commit" "$published_commits"; then
        ostree gpg-sign --repo="$site/repo" --gpg-homedir="$GNUPGHOME" "$commit" "$key"
      fi
    done
    flatpak build-update-repo --prune --gpg-sign="$key" --gpg-homedir="$GNUPGHOME" "$site/repo"
    ;;

  refs)
    for channel in stable snapshot; do
      cp "$here/$app.$channel.flatpakref" "$site/"
      if [ -n "$key" ]; then
        printf 'GPGKey=%s\n' "$(gpg --batch --export "$key" | base64 -w0)" >> "$site/$app.$channel.flatpakref"
      fi
    done
    ;;

  *) echo "unknown command: $command" >&2; exit 2 ;;
esac
