package com.getpcpanel.util.version;

import static com.getpcpanel.util.version.Version.SNAPSHOT_POSTFIX;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.lang3.SystemUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.util.SharedHttpClient;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.version.Version.SemVer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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

    /** Where a release asset's address points, and where GitHub sends its download on to. */
    static final Set<String> ASSET_HOSTS = Set.of("github.com");
    static final Set<String> DOWNLOAD_HOSTS = Set.of("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com");
    private static final int MAX_REDIRECTS = 5;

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
    private AutoUpdateService.UpdateTarget resolveTarget(boolean latest) throws IOException, InterruptedException {
        if (!isSupported()) {
            throw new AutoUpdateService.UpdateException("Automatic updates are only available on an installed Windows build.");
        }

        var url = "https://api.github.com/repos/" + UpdateSource.GITHUB_REPO + "/releases?per_page=" + UpdateSource.RELEASES_PAGE;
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

        var installerUrl = findInstallerAsset(root, target.id());
        if (installerUrl == null) {
            throw new AutoUpdateService.UpdateException("Release " + target.versionDisplay() + " has no Windows installer to download.");
        }
        return new AutoUpdateService.UpdateTarget(target.versionDisplay(), installerUrl);
    }

    /**
     * Pick the release to install.
     * <ul>
     *   <li>{@code latest} — update to the newest available, filtered by {@code includePrereleases} (the
     *       user's "check for pre-release versions" choice).</li>
     *   <li>otherwise — reinstall the current version. A release build matches its exact named release. A
     *       {@code currentIsSnapshot} build takes the pre-release that holds exactly this build, a branch's own
     *       included; when none does any more (the rolling tags only keep the newest build) it takes the newest
     *       build of the update channels.</li>
     * </ul>
     */
    static Version chooseTarget(Version[] releases, boolean latest, boolean includePrereleases, boolean currentIsSnapshot, SemVer currentSemVer, int build) {
        if (latest) {
            return selectLatest(releases, includePrereleases);
        }
        if (currentIsSnapshot) {
            var same = selectCurrent(releases, currentSemVer, true, build);
            return same != null ? same : selectLatest(releases, true);
        }
        return selectCurrent(StreamEx.of(releases).filter(Version::onUpdateChannel).toArray(Version[]::new), currentSemVer, false, build);
    }

    /** Newest release of the update channels, optionally including pre-releases (snapshots) rather than stable-only. */
    static Version selectLatest(Version[] releases, boolean includePrereleases) {
        return StreamEx.of(releases)
                       .filter(Version::onUpdateChannel)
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

    /** The {@code browser_download_url} of the setup asset in the release with the given id, or null. */
    private String findInstallerAsset(JsonNode releasesRoot, int releaseId) {
        for (var release : releasesRoot) {
            if (release.path("id").asInt(0) != releaseId) {
                continue;
            }
            for (var asset : release.path("assets")) {
                var name = asset.path("name").asString("");
                if (SETUP_ASSET.matcher(name).matches()) {
                    return asset.path("browser_download_url").asString(null);
                }
            }
        }
        return null;
    }

    private AutoUpdateService.UpdateTarget performUpdate(AutoUpdateService.UpdateTarget target) throws IOException, InterruptedException {
        var installer = downloadInstaller(URI.create(target.installerUrl()));
        log.info("Update {} downloaded to {}; launching the silent installer", target.version(), installer);

        var command = StreamEx.of(installer.toString()).append(SILENT_INSTALL_ARGS).toList();
        // Start detached: the installer must outlive this process, which it closes (WM_CLOSE) and then
        // relaunches. We do not wait for it.
        processes.launch(installer.getParent().toFile(), command.toArray(String[]::new));
        return target;
    }

    private Path downloadInstaller(URI installerUrl) throws IOException, InterruptedException {
        // Not deleteOnExit: the installer runs from this file and we exit moments later (it closes us), so
        // deleting it on shutdown could race the installer still reading it. The OS cleans %TEMP% instead.
        var dir = Files.createTempDirectory("pcpanel-update-");
        var fileName = installerName(installerUrl);
        var target = dir.resolve(fileName);

        var response = openDownload(installerUrl);
        if (response.statusCode() / 100 != 2) {
            response.body().close();
            throw new AutoUpdateService.UpdateException("Downloading the installer failed with HTTP " + response.statusCode() + ".");
        }
        try (var in = response.body()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    /**
     * Requests the asset, following GitHub's redirect to its CDN by hand so that every address on the way is checked
     * before it is asked. The client is built here rather than as a static field to keep it out of the native-image
     * build heap; the shared one is not used since it has settings of its own.
     */
    private static HttpResponse<InputStream> openDownload(URI url) throws IOException, InterruptedException {
        var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        var next = checkDownload(url, ASSET_HOSTS);
        for (var redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            var response = client.send(HttpRequest.newBuilder(next).build(), HttpResponse.BodyHandlers.ofInputStream());
            var location = response.headers().firstValue("location").orElse(null);
            if (response.statusCode() / 100 != 3 || location == null) {
                return response;
            }
            response.body().close();
            next = checkDownload(next.resolve(location), DOWNLOAD_HOSTS);
        }
        throw new AutoUpdateService.UpdateException("Downloading the installer was redirected too often.");
    }

    /** {@code url} when it is HTTPS on one of {@code hosts}; the installer is run, so it comes from nowhere else. */
    static URI checkDownload(URI url, Set<String> hosts) {
        if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null || !hosts.contains(url.getHost().toLowerCase(Locale.ROOT))
                || url.getRawUserInfo() != null || url.getPort() != -1 && url.getPort() != 443) {
            throw new AutoUpdateService.UpdateException("The installer would come from " + url.getScheme() + "://" + url.getHost() + ", which is not GitHub, so it was not downloaded.");
        }
        return url;
    }

    /** The file name the download is saved under, inside the folder made for it. */
    static String installerName(URI installerUrl) {
        var path = installerUrl.getRawPath();
        var name = URLDecoder.decode(path.substring(path.lastIndexOf('/') + 1).replace("+", "%2B"), StandardCharsets.UTF_8);
        if (name.contains("/") || name.contains("\\") || name.contains("..")) {
            throw new AutoUpdateService.UpdateException("The installer has an unusable file name.");
        }
        return name.toLowerCase(Locale.ROOT).endsWith(".exe") ? name : "PCPanel-setup.exe";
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
