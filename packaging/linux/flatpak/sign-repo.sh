#!/usr/bin/env bash
# Signs the hosted Flatpak repository and puts the public key in the .flatpakref install files. Flatpak only
# lets a regular user update a system-wide install from a GPG-verified repository.
#
#   sign-repo.sh import <site>        import the signing key and print its fingerprint
#   sign-repo.sh sign   <site> <key>  sign every commit without a signature of this key, then the repository index
#   sign-repo.sh refs   <site> <key>  copy the .flatpakref files into <site>, with the public key in them
#
# FLATPAK_GPG_PRIVATE_KEY holds the armored private key, without a passphrase. GNUPGHOME must be a directory of
# its own, so no other key can be picked. Without a private key, `import` prints nothing and the other two leave
# the repository unsigned, which only a build that does not publish may do (PUBLISHES=true refuses it).
set -euo pipefail

command=${1:?usage: sign-repo.sh import|sign|refs <site> [key]}
site=${2:?site directory missing}
key=${3:-}
here=$(cd "$(dirname "$0")" && pwd)
app=com.getpcpanel.PCPanel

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

  sign)
    if [ -z "$key" ]; then
      flatpak build-update-repo --prune "$site/repo"
      exit 0
    fi
    # Commits taken from the published repository are signed already, and signing one again adds a second signature.
    key_ids=$(gpg --batch --with-colons --list-keys "$key" | awk -F: '$1 == "pub" || $1 == "sub" { print $5 }')
    for ref in $(ostree refs --repo="$site/repo"); do
      if ! grep -qF "$key_ids" <<< "$(ostree show --repo="$site/repo" "$ref")"; then
        ostree gpg-sign --repo="$site/repo" --gpg-homedir="$GNUPGHOME" "$ref" "$key"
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
