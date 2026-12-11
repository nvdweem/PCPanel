package com.getpcpanel.util.version;

import static com.getpcpanel.util.version.Version.SNAPSHOT_POSTFIX;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.X509Certificate;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.util.SharedHttpClient;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.version.Version.SemVer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Windows self-update: downloads a GitHub release's Inno Setup installer and runs it silently, so the
 * user gets a one-click "Update &amp; restart" instead of downloading and clicking through the installer
 * by hand.
 *
 * <p>Only supported on a Windows <em>installed</em> build (native image). Elsewhere — Linux/macOS, or a
 * dev/JVM run on Windows — {@link #isSupported()} is false and the UI keeps linking to the release
 * download page instead. The install itself is unattended: the installer keeps the existing install
 * directory (its {@code AppId} matches), {@code TrayServiceWin} closes the running app on the installer's
 * {@code WM_CLOSE}, and the installer relaunches it via its {@code /UPDATE} {@code [Run]} entry (see
 * {@code packaging/windows/pcpanel.iss}).
 *
 * <p>The downloaded installer only runs once {@link #checkInstaller} accepts it: it must match the digest its
 * release reports and carry an intact Authenticode signature made with a key pinned in
 * {@link UpdateSource#INSTALLER_SIGNING_KEYS}.
 */
@Log4j2
@ApplicationScoped
public class WindowsInstallerUpdater implements PlatformUpdater {
    // Inno Setup silent-install switches: no UI, no message boxes, don't reboot. /UPDATE=1 is our own
    // switch that tells the script to relaunch the app after a silent update (its [Run] "Launch now"
    // entry is skipifsilent and would otherwise not fire).
    private static final String[] SILENT_INSTALL_ARGS = { "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/UPDATE=1" };
    // The Windows installer asset produced by CI is named "PCPanel-<version>-setup.exe".
    static final Pattern SETUP_ASSET = Pattern.compile("(?i)^pcpanel-.*setup\\.exe$");

    @Inject ObjectMapper objectMapper;
    @Inject ProcessHelper processes;
    @Inject com.getpcpanel.profile.SaveService save;

    @ConfigProperty(name = "pcpanel.version") String version;
    @ConfigProperty(name = "pcpanel.build") int build;

    /** True only where an unattended installer update can run: a Windows native-image install. */
    public boolean isSupported() {
        return SystemUtils.IS_OS_WINDOWS && isNativeImage();
    }

    /** Download and silently install the newest available release, then restart. */
    @Override
    public AutoUpdateService.UpdateTarget updateToLatest() throws IOException, InterruptedException {
        return performUpdate(resolveTarget(true));
    }

    /**
     * Debug/testing: re-download and reinstall the <em>currently running</em> version through the exact
     * same path, so the update mechanism can be exercised without waiting for a newer release.
     */
    @Override
    public AutoUpdateService.UpdateTarget reinstallCurrent() throws IOException, InterruptedException {
        return performUpdate(resolveTarget(false));
    }

    /**
     * Pick the release to install and its Windows installer asset. {@code latest=true} chooses the newest
     * release of the matching type (stable for a release build, including pre-releases for a snapshot);
     * {@code latest=false} chooses the release that matches the currently running version.
     */
    private ResolvedInstaller resolveTarget(boolean latest) throws IOException, InterruptedException {
        if (!isSupported()) {
            throw new AutoUpdateService.UpdateException("Automatic updates are only available on an installed Windows build.");
        }

        var url = "https://api.github.com/repos/" + UpdateSource.GITHUB_REPO + "/releases?per_page=20";
        var request = HttpRequest.newBuilder(URI.create(url)).header("Accept", "application/vnd.github+json").build();
        var response = SharedHttpClient.get().send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new AutoUpdateService.UpdateException("GitHub returned HTTP " + response.statusCode() + " while looking for the installer.");
        }

        var root = objectMapper.readTree(response.body());
        var releases = objectMapper.treeToValue(root, Version[].class);
        var target = chooseTarget(releases, latest, save.get().isCheckForPreReleases(), isSnapshot(), currentSemVer(), build);
        if (target == null) {
            throw new AutoUpdateService.UpdateException(latest
                    ? "No suitable release was found to update to."
                    : "Could not find a release matching the running version (" + versionDisplay() + ") to reinstall.");
        }

        var installer = findInstallerAsset(root, target.id());
        if (installer == null) {
            throw new AutoUpdateService.UpdateException("Release " + target.versionDisplay() + " has no Windows installer to download.");
        }
        return new ResolvedInstaller(new AutoUpdateService.UpdateTarget(target.versionDisplay(), installer.url()), installer.digest());
    }

    /** The release to install, and the {@code sha256:<hex>} digest GitHub reports for its installer (null when it reports none). */
    private record ResolvedInstaller(AutoUpdateService.UpdateTarget target, @Nullable String digest) {}

    /** A release's installer asset: its download URL and the digest GitHub computed when it was uploaded. */
    record InstallerAsset(String url, @Nullable String digest) {}

    /**
     * Pick the release to install.
     * <ul>
     *   <li>{@code latest} — update to the newest available, filtered by {@code includePrereleases} (the
     *       user's "check for pre-release versions" choice).</li>
     *   <li>otherwise — reinstall the current version. A {@code currentIsSnapshot} build has no per-build
     *       release to match (all snapshots share the rolling {@code latest-snapshot} pre-release), so it
     *       targets the newest pre-release; a release build matches its exact named release.</li>
     * </ul>
     */
    static Version chooseTarget(Version[] releases, boolean latest, boolean includePrereleases, boolean currentIsSnapshot, SemVer currentSemVer, int build) {
        if (latest) {
            return selectLatest(releases, includePrereleases);
        }
        if (currentIsSnapshot) {
            return selectLatest(releases, true); // rolling snapshot channel: no exact per-build release
        }
        return selectCurrent(releases, currentSemVer, false, build);
    }

    /** Newest release, optionally including pre-releases (snapshots) rather than stable-only. */
    static Version selectLatest(Version[] releases, boolean includePrereleases) {
        return StreamEx.of(releases)
                       .sorted(Comparator.comparing(Version::semVer).reversed())
                       .filter(v -> includePrereleases || !v.prerelease())
                       .findFirst()
                       .orElse(null);
    }

    /** The release matching the running version (same semver, and same build number for a snapshot). */
    static Version selectCurrent(Version[] releases, SemVer currentSemVer, boolean snapshot, int build) {
        return StreamEx.of(releases)
                       .filter(v -> v.semVer().compareTo(currentSemVer) == 0 && (!snapshot || v.getBuild() == build))
                       .findFirst()
                       .orElse(null);
    }

    /** The setup asset of the release with the given id, or null. */
    static @Nullable InstallerAsset findInstallerAsset(JsonNode releasesRoot, int releaseId) {
        for (var release : releasesRoot) {
            if (release.path("id").asInt() != releaseId) {
                continue;
            }
            for (var asset : release.path("assets")) {
                var name = asset.path("name").asText("");
                if (SETUP_ASSET.matcher(name).matches()) {
                    var url = asset.path("browser_download_url").asText(null);
                    return url == null ? null : new InstallerAsset(url, asset.path("digest").asText(null));
                }
            }
        }
        return null;
    }

    private AutoUpdateService.UpdateTarget performUpdate(ResolvedInstaller resolved) throws IOException, InterruptedException {
        var target = resolved.target();
        var installer = downloadInstaller(URI.create(target.installerUrl()));
        try {
            var signer = checkInstaller(installer, resolved.digest(), UpdateSource.INSTALLER_SIGNING_KEYS);
            log.info("Update {} downloaded to {}, signed by {}; launching the silent installer", target.version(), installer, signer);
        } catch (AutoUpdateService.UpdateException e) {
            deleteQuietly(installer);
            throw e;
        }

        var command = StreamEx.of(installer.toString()).append(SILENT_INSTALL_ARGS).toList();
        // Start detached: the installer must outlive this process, which it closes (WM_CLOSE) and then
        // relaunches. We do not wait for it.
        processes.launch(installer.getParent().toFile(), command.toArray(String[]::new));
        return target;
    }

    /**
     * Refuse an installer that is not exactly what the release published, signed with one of {@code trustedKeys}.
     * The digest check catches a corrupted or swapped download; the signature check is what matters, since the
     * digest comes from the same GitHub release as the file. Returns the signer's subject, for the log.
     */
    static String checkInstaller(Path installer, @Nullable String expectedDigest, Set<String> trustedKeys) throws IOException {
        if (StringUtils.isNotBlank(expectedDigest)) {
            var expected = expectedDigest.toLowerCase(Locale.ROOT);
            if (!expected.startsWith("sha256:")) {
                log.warn("Ignoring the installer digest in an unknown format: {}", expectedDigest);
            } else if (!expected.substring("sha256:".length()).equals(sha256(installer))) {
                log.error("Installer {} does not match the digest {} its release reports", installer, expectedDigest);
                throw new AutoUpdateService.UpdateException("The downloaded installer does not match the release; the update was cancelled. Please try again later.");
            }
        }

        X509Certificate signer;
        try {
            signer = AuthenticodeVerifier.verify(installer);
        } catch (AuthenticodeVerifier.InvalidSignatureException e) {
            log.error("Installer {} has no valid signature: {}", installer, e.getMessage());
            throw new AutoUpdateService.UpdateException("The downloaded installer is not validly signed (" + e.getMessage()
                    + "), so it was not run. Please download the update from the release page instead.");
        }
        var key = AuthenticodeVerifier.publicKeySha256(signer);
        if (!trustedKeys.contains(key)) {
            log.error("Installer {} is signed by {} (key {}), which is not a PCPanel signing key", installer, signer.getSubjectX500Principal(), key);
            throw new AutoUpdateService.UpdateException("The downloaded installer is not signed by PCPanel, so it was not run. "
                    + "Please download the update from the release page instead.");
        }
        return signer.getSubjectX500Principal().getName();
    }

    private static String sha256(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            var digest = MessageDigest.getInstance("SHA-256");
            in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), digest));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static void deleteQuietly(Path installer) {
        try {
            Files.deleteIfExists(installer);
            Files.deleteIfExists(installer.getParent());
        } catch (IOException e) {
            log.debug("Could not remove {}: {}", installer, e.toString());
        }
    }

    private Path downloadInstaller(URI installerUrl) throws IOException, InterruptedException {
        // Not deleteOnExit: the installer runs from this file and we exit moments later (it closes us), so
        // deleting it on shutdown could race the installer still reading it. The OS cleans %TEMP% instead.
        var dir = Files.createTempDirectory("pcpanel-update-");
        var fileName = installerName(installerUrl);
        var target = dir.resolve(fileName);

        // GitHub asset URLs redirect to a CDN, so this client must follow redirects (the shared client
        // does not). Built lazily here rather than as a static field to keep it out of the native-image
        // build heap.
        var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
        var request = HttpRequest.newBuilder(installerUrl).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() / 100 != 2) {
            throw new AutoUpdateService.UpdateException("Downloading the installer failed with HTTP " + response.statusCode() + ".");
        }
        try (var in = response.body()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    private static String installerName(URI installerUrl) {
        var path = installerUrl.getPath();
        var name = path.substring(path.lastIndexOf('/') + 1);
        return name.toLowerCase().endsWith(".exe") ? name : "PCPanel-setup.exe";
    }

    private SemVer currentSemVer() {
        var semVer = SemVer.fromName(version);
        return isSnapshot() ? semVer.withBuild(build) : semVer;
    }

    private boolean isSnapshot() {
        return version.endsWith(SNAPSHOT_POSTFIX);
    }

    private String versionDisplay() {
        return isSnapshot() ? version + " (" + build + ")" : version;
    }

    @SuppressWarnings("AccessOfSystemProperties")
    private static boolean isNativeImage() {
        return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
    }
}
