package com.getpcpanel.util.version;

import java.util.Set;

/**
 * The GitHub repository whose releases the version check and self-updater read, hardcoded rather than
 * read from configuration. The update path downloads and runs an installer, so the source it trusts must
 * not be redirectable at runtime: as a {@code @ConfigProperty} it could be pointed at an attacker-
 * controlled repository by a system property, an environment variable, or a
 * {@code config/application.properties} dropped next to the executable. A constant cannot be overridden by
 * any config source. A fork that ships its own releases changes this one value and rebuilds.
 */
public final class UpdateSource {
    /** {@code owner/repo} on github.com whose releases are the update source. */
    public static final String GITHUB_REPO = "nvdweem/PCPanel";

    /**
     * The update keys this build trusts: Ed25519 keys named by the SHA-256 of their SubjectPublicKeyInfo
     * ({@link UpdateSignatures#keyId}). Every self-update installs only what a release's signed manifest lists, and
     * that manifest must be signed by one of these keys or by a key one of them endorsed (see {@link UpdateSignatures}).
     *
     * <p>The update key is the project's own and has nothing to do with the code-signing certificate, so that
     * certificate can be renewed or replaced (test to production) without any effect on updates. To move to a new update
     * key, endorse it with the current one ({@code packaging/update-keys/endorse.sh}): installs that only know the old
     * key accept releases signed with the new one from then on, however long they wait to update. Add the new key here
     * as well, so builds made after the move trust it directly. Keys and endorsements are public; only the private keys
     * are secret (the {@code UPDATE_SIGNING_KEY} Actions secret holds the current one).
     */
    public static final Set<String> UPDATE_KEYS = Set.of();

    /**
     * Keys that are never trusted, even when pinned or endorsed: a key that leaked goes here, together with a new key in
     * {@link #UPDATE_KEYS}. Installs older than the build that lists it still trust it, which no signature scheme can
     * prevent; it stops at the first update made with this list.
     */
    public static final Set<String> REVOKED_UPDATE_KEYS = Set.of();

    private UpdateSource() {
    }
}
