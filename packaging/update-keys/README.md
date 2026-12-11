# Update signing keys

Every self-update (Windows installer, AppImage, Flatpak, macOS disk image) installs only what the release's
**signed update manifest** (`pcpanel-update.json`) lists: the SHA-256 of each release file, and the OSTree commit
each Flatpak branch was published at. CI writes and signs it (`packaging/update-manifest.sh`); the app verifies it
with the keys pinned in `UpdateSource.UPDATE_KEYS` (`com.getpcpanel.util.version.UpdateSignatures`).

The update key is the project's own Ed25519 key. It has nothing to do with the code-signing certificate, so that
certificate (SignPath's test certificate today, a production one later, renewals after that) can change at any time
without affecting updates.

The scripts need OpenSSL 3 and jq (Linux, or Git Bash on Windows with jq installed; macOS's own `openssl` is
LibreSSL, use Homebrew's `openssl@3`).

## Setting it up (once)

1. `bash packaging/update-keys/new-key.sh pcpanel-update-1.pem`. Keep the file offline (a password manager, an
   encrypted drive). Never commit it.
2. Paste the printed key id into `UpdateSource.UPDATE_KEYS`.
3. Store the file's contents as the **`UPDATE_SIGNING_KEY`** Actions secret of the repository.

A release that feeds the `latest`/`latest-snapshot` channels fails to publish without the secret.

## Moving to a new key (rotation)

No release has to go out first, and installs that wait years to update keep working.

1. `bash packaging/update-keys/new-key.sh pcpanel-update-2.pem`
2. `bash packaging/update-keys/endorse.sh pcpanel-update-1.pem pcpanel-update-2.pem`: the old key signs that the new
   one is trusted. Commit the updated `endorsements.json` (it is public); CI copies it into every manifest.
3. Add the new key id to `UpdateSource.UPDATE_KEYS` (builds from now on trust it directly), and replace the
   `UPDATE_SIGNING_KEY` secret with the new key.

An install that only knows key 1 accepts a release signed with key 2 because the manifest carries the endorsement.
Endorsements chain: key 2 can later endorse key 3, and so on. Keep the endorsements in the file for as long as
installs from before them may still update.

## When a key leaked

Anyone holding it can sign manifests that installs trusting it accept, and no signature scheme can take that back for
installs that already trust it. What can be done:

1. Make a new key and add its id to `UpdateSource.UPDATE_KEYS`; add the leaked key's id to
   `UpdateSource.REVOKED_UPDATE_KEYS`; remove the leaked key's endorsements of other keys from `endorsements.json`.
2. Sign the next release with the new key, endorsed by the leaked one (so existing installs still reach it): from
   that release on, installs refuse anything signed with the leaked key.
3. Tell users, so those who have not updated yet update now.
