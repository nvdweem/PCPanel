package com.getpcpanel.util.version;

import static com.getpcpanel.util.version.Version.SNAPSHOT_POSTFIX;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.SystemUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.util.SharedHttpClient;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.os.ProgramFiles;
import com.getpcpanel.util.version.Version.SemVer;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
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
 *
 * <p>Only an installer that CI signed runs: the release's {@link UpdateManifest} must carry a signature by one of
 * {@link UpdateSource#TRUSTED_KEYS} and name this release, a version that is no step back and the exact installer. The
 * checked file stays open ({@link InstallerFile}), so nothing can replace it before it runs.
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
    /** A manifest is a few hundred bytes. */
    static final int MAX_MANIFEST_BYTES = 64 * 1024;
    private static final String TEMP_PREFIX = "pcpanel-update-";
    /** Where an install under Program Files downloads to, inside its own folder. */
    static final String PROTECTED_FOLDER = "updates";
    /** After an update the installer still runs when it starts PCPanel again, so its file can't be deleted right away. */
    private static final Duration CLEANUP_DELAY = Duration.ofMinutes(2);

    @Inject ObjectMapper objectMapper;
    @Inject ProcessHelper processes;
    @Inject com.getpcpanel.profile.SaveService save;

    @ConfigProperty(name = "pcpanel.version") String version;
    @ConfigProperty(name = "pcpanel.build") int build;

    /** Installers that were started, held open until PCPanel exits: Setup starts its file again when it asks for elevation. */
    private final List<InstallerFile> started = new ArrayList<>();

    /** The release to install and the addresses of the files it needs; without a manifest those two are null. */
    record Download(Version release, String installerUrl, @Nullable String manifestUrl, @Nullable String signatureUrl) {
    }

    /** Opens a release's file for reading, or throws when it can't be had. */
    @FunctionalInterface
    interface Assets {
        InputStream open(URI url) throws IOException, InterruptedException;
    }

    /** Deletes what earlier updates left in the install folder; the temp folder is Windows' own to clean. */
    void onStart(@Observes StartupEvent event) {
        if (!isSupported()) {
            return;
        }
        var leftovers = leftovers(installFolder());
        if (!leftovers.isEmpty()) {
            CompletableFuture.delayedExecutor(CLEANUP_DELAY.toSeconds(), TimeUnit.SECONDS).execute(() -> leftovers.forEach(FileUtils::deleteQuietly));
        }
    }

    /** True only where an unattended installer update can run: a Windows native-image install. */
    public boolean isSupported() {
        return SystemUtils.IS_OS_WINDOWS && isNativeImage();
    }

    /** Download and silently install the newest available release, then restart. */
    @Override
    public AutoUpdateService.UpdateTarget updateToLatest() throws IOException, InterruptedException {
        return performUpdate(resolveTarget(true), currentSemVer());
    }

    /**
     * Debug/testing: re-download and reinstall the <em>currently running</em> version through the exact
     * same path, so the update mechanism can be exercised without waiting for a newer release.
     */
    @Override
    public AutoUpdateService.UpdateTarget reinstallCurrent() throws IOException, InterruptedException {
        return performUpdate(resolveTarget(false), null);
    }

    /**
     * Pick the release to install and its Windows installer asset. {@code latest=true} chooses the newest
     * release of the matching type (stable for a release build, including pre-releases for a snapshot);
     * {@code latest=false} chooses the release that matches the currently running version.
     */
    private Download resolveTarget(boolean latest) throws IOException, InterruptedException {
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

        var installerUrl = findAsset(root, target.id(), name -> SETUP_ASSET.matcher(name).matches());
        if (installerUrl == null) {
            throw new AutoUpdateService.UpdateException("Release " + target.versionDisplay() + " has no Windows installer to download.");
        }
        return new Download(target, installerUrl, findAsset(root, target.id(), UpdateManifest.FILE_NAME::equals), findAsset(root, target.id(), UpdateManifest.SIGNATURE_NAME::equals));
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

    /** The {@code browser_download_url} of the first asset with a matching name in the release with the given id, or null. */
    private static @Nullable String findAsset(JsonNode releasesRoot, int releaseId, Predicate<String> wanted) {
        for (var release : releasesRoot) {
            if (release.path("id").asInt(0) != releaseId) {
                continue;
            }
            for (var asset : release.path("assets")) {
                if (wanted.test(asset.path("name").asString(""))) {
                    return asset.path("browser_download_url").asString(null);
                }
            }
        }
        return null;
    }

    /** {@code running} is the version an update may not go below, or null to reinstall. */
    private synchronized AutoUpdateService.UpdateTarget performUpdate(Download target, @Nullable SemVer running) throws IOException, InterruptedException {
        leftovers(installFolder()).forEach(FileUtils::deleteQuietly);
        var folder = createDownloadFolder(installFolder());
        InstallerFile installer = null;
        try {
            installer = fetchInstaller(target, UpdateSource.TRUSTED_KEYS, running, folder, WindowsInstallerUpdater::openAsset);
            log.info("Update {} downloaded to {}; launching the silent installer", target.release().versionDisplay(), installer.path());

            var command = StreamEx.of(installer.path().toString()).append(SILENT_INSTALL_ARGS).toList();
            // Start detached: the installer must outlive this process, which it closes (WM_CLOSE) and then
            // relaunches. We do not wait for it.
            processes.launch(folder.toFile(), command.toArray(String[]::new));
        } catch (IOException | InterruptedException | RuntimeException e) {
            IOUtils.closeQuietly(installer);
            FileUtils.deleteQuietly(folder.toFile());
            throw e;
        }
        started.add(installer);
        return new AutoUpdateService.UpdateTarget(target.release().versionDisplay(), target.installerUrl());
    }

    /**
     * Downloads the installer into {@code folder} and returns it open, once it is proven to be the one CI signed for this
     * release. The manifest comes first, so an update that would be refused anyway is not downloaded. Leaves nothing
     * behind when it throws.
     */
    static InstallerFile fetchInstaller(Download target, List<String> trustedKeys, @Nullable SemVer running, Path folder, Assets assets) throws IOException, InterruptedException {
        var url = URI.create(target.installerUrl());
        var path = folder.resolve(installerName(url));
        var expected = trustedKeys.isEmpty() ? null : signedInstaller(target, trustedKeys, running, path.getFileName().toString(), assets);
        InstallerFile file = null;
        try {
            try (var in = assets.open(url); var out = Files.newOutputStream(path)) {
                // One byte more than expected is enough to see that it is another file.
                IOUtils.copyLarge(in, out, 0, expected == null ? Long.MAX_VALUE : expected.size() + 1);
            }
            file = InstallerFile.open(path);
            if (expected != null) {
                file.require(expected);
            }
            return file;
        } catch (IOException | InterruptedException | RuntimeException e) {
            IOUtils.closeQuietly(file);
            FileUtils.deleteQuietly(path.toFile());
            throw e;
        }
    }

    /** What the release's signed manifest says about the installer called {@code name}. */
    private static UpdateManifest.Installer signedInstaller(Download target, List<String> trustedKeys, @Nullable SemVer running, String name, Assets assets)
            throws IOException, InterruptedException {
        if (target.manifestUrl() == null || target.signatureUrl() == null) {
            throw new AutoUpdateService.UpdateException("Release " + target.release().versionDisplay() + " is not signed for automatic updates. You can download it from the release page.");
        }
        var manifest = UpdateManifest.read(readSmall(target.manifestUrl(), assets), readSmall(target.signatureUrl(), assets), trustedKeys);
        manifest.requireFor(target.release(), running);
        return manifest.installer(name);
    }

    private static byte[] readSmall(String url, Assets assets) throws IOException, InterruptedException {
        try (var in = assets.open(URI.create(url))) {
            var bytes = in.readNBytes(MAX_MANIFEST_BYTES + 1);
            if (bytes.length > MAX_MANIFEST_BYTES) {
                throw new AutoUpdateService.UpdateException("The update's description is too large, so it was not installed.");
            }
            return bytes;
        }
    }

    /** The folder of the running executable when it is under Program Files, else null. */
    private static @Nullable Path installFolder() {
        return ProcessHandle.current().info().command()
                            .filter(exe -> ProgramFiles.contains(ProgramFiles.folders(), exe))
                            .map(Path::of).map(Path::getParent).orElse(null);
    }

    /**
     * A new folder for one download. Running as administrator from Program Files, that is one inside the install folder, where
     * only administrators can write: a program without those rights then can't put anything next to an installer that runs
     * with them. Without administrator rights PCPanel can't write there itself, and uses the temp folder.
     */
    static Path createDownloadFolder(@Nullable Path installFolder) throws IOException {
        if (installFolder != null) {
            try {
                return Files.createTempDirectory(Files.createDirectories(installFolder.resolve(PROTECTED_FOLDER)), TEMP_PREFIX);
            } catch (AccessDeniedException e) {
                log.debug("Not running as administrator; downloading to the temp folder");
            }
        }
        return Files.createTempDirectory(TEMP_PREFIX);
    }

    static List<File> leftovers(@Nullable Path installFolder) {
        var folders = installFolder == null ? null : installFolder.resolve(PROTECTED_FOLDER).toFile().listFiles();
        return folders == null ? List.of() : List.of(folders);
    }

    /** The contents of a release's asset. */
    private static InputStream openAsset(URI url) throws IOException, InterruptedException {
        var response = openDownload(url);
        if (response.statusCode() / 100 != 2) {
            response.body().close();
            throw new AutoUpdateService.UpdateException("Downloading the update failed with HTTP " + response.statusCode() + ".");
        }
        return response.body();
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
        throw new AutoUpdateService.UpdateException("Downloading the update was redirected too often.");
    }

    /** {@code url} when it is HTTPS on one of {@code hosts}; the installer is run, so it comes from nowhere else. */
    static URI checkDownload(URI url, Set<String> hosts) {
        if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null || !hosts.contains(url.getHost().toLowerCase(Locale.ROOT))
                || url.getRawUserInfo() != null || url.getPort() != -1 && url.getPort() != 443) {
            throw new AutoUpdateService.UpdateException("The update would come from " + url.getScheme() + "://" + url.getHost() + ", which is not GitHub, so it was not downloaded.");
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
