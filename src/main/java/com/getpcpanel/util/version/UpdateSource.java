package com.getpcpanel.util.version;

import java.util.List;

/**
 * The GitHub repository whose releases the version check and self-updater read, hardcoded rather than
 * read from configuration. The update path downloads and runs an installer, so the source it trusts must
 * not be redirectable at runtime: as a {@code @ConfigProperty} it could be pointed at an attacker-
 * controlled repository by a system property, an environment variable, or a
 * {@code config/application.properties} dropped next to the executable. A constant cannot be overridden by
 * any config source. A fork that ships its own releases changes the values here and rebuilds.
 */
public final class UpdateSource {
    /** {@code owner/repo} on github.com whose releases are the update source. */
    public static final String GITHUB_REPO = "nvdweem/PCPanel";

    /**
     * The Ed25519 public keys (X.509, base64) whose signature on a release's {@link UpdateManifest} the Windows,
     * AppImage and macOS updaters accept; {@code packaging/sign-update-manifest.sh} signs with the private one. It is independent of the
     * code signing certificate. To replace the key, ship a version that lists the old and the new one, and sign with the
     * new one once installs have that version. An empty list turns the check off, for a fork that ships releases without
     * a key of its own.
     */
    static final List<String> TRUSTED_KEYS = List.of(
            "MCowBQYDK2VwAyEAnArfj6QjhgBAlp32ofN4UlbqtyO7L+D1+kJmGSoU8iE=");

    /** Releases asked for at once: enough that branches' test builds don't push the update channels off the list. */
    static final int RELEASES_PAGE = 50;

    private UpdateSource() {
    }
}
