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
     * The keys a downloaded Windows installer may be signed with: the SHA-256 of each certificate's
     * SubjectPublicKeyInfo, as {@link AuthenticodeVerifier#publicKeySha256} computes it. The self-updater runs an
     * installer only when its Authenticode signature is intact and made with one of these keys, so a release asset
     * that was replaced, or a download that was tampered with, is refused even though it came from
     * {@link #GITHUB_REPO}. Releases are signed through SignPath with its test certificate for this project, which
     * Windows does not trust; pinning its key is what makes that signature mean something here.
     *
     * <p>A new signing key (a production certificate, a renewal with a new key) is added here in a release
     * <em>before</em> any installer is signed with it, and the old key stays until no supported install still needs
     * it: an install only ever accepts the keys of its own build. A fork signing its own releases replaces these
     * with its own keys, alongside {@link #GITHUB_REPO}.
     */
    public static final Set<String> INSTALLER_SIGNING_KEYS = Set.of(
            // CN=Test certificate for 'PCPanel - Community Edition [OSS]' (SignPath test-signing), valid 2026-10-08 to 2029-10-08.
            "072e96f6d7a60c346a1cd9ddf66a7bc18d044e727aa843c025c4b566afa2f844");

    private UpdateSource() {
    }
}
