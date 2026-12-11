package com.getpcpanel.util.version;

import static com.getpcpanel.util.version.Version.SNAPSHOT_POSTFIX;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.version.Version.SemVer;

import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * A transport that downloads one file of a release and installs it: the Windows installer, the macOS disk image. It
 * picks the release, downloads the file, and hands it to {@link #install} only once the release's signed manifest
 * vouches for exactly that content ({@link SignedReleases}).
 */
@Log4j2
abstract class DownloadingUpdater implements PlatformUpdater {
    @Inject ObjectMapper objectMapper;
    @Inject SaveService save;
    @Inject SignedReleases signedReleases;

    @ConfigProperty(name = "pcpanel.version") String version;
    @ConfigProperty(name = "pcpanel.build") int build;

    /** The release asset this transport installs. */
    abstract Pattern assetPattern();

    /** What to tell the user when no transport supports the running install. */
    abstract String unsupportedMessage();

    /** Install the verified {@code file}, then make sure the app restarts on the new version. */
    abstract void install(Path file, String version) throws IOException, InterruptedException;

    @Override
    public AutoUpdateService.UpdateTarget updateToLatest() throws IOException, InterruptedException {
        return performUpdate(true);
    }

    @Override
    public AutoUpdateService.UpdateTarget reinstallCurrent() throws IOException, InterruptedException {
        return performUpdate(false);
    }

    private AutoUpdateService.UpdateTarget performUpdate(boolean latest) throws IOException, InterruptedException {
        if (!isSupported()) {
            throw new AutoUpdateService.UpdateException(unsupportedMessage());
        }
        var releasesRoot = signedReleases.releases();
        var releases = objectMapper.treeToValue(releasesRoot, Version[].class);
        var target = chooseTarget(releases, latest, save.get().isCheckForPreReleases(), isSnapshot(), currentSemVer(), build);
        if (target == null) {
            throw new AutoUpdateService.UpdateException(latest
                    ? "No suitable release was found to update to."
                    : "Could not find a release matching the running version (" + versionDisplay() + ") to reinstall.");
        }
        var release = releaseById(releasesRoot, target.id());
        var asset = release == null ? null : SignedReleases.asset(release, assetPattern());
        if (asset == null) {
            throw new AutoUpdateService.UpdateException("Release " + target.versionDisplay() + " has nothing to download for this system.");
        }

        var manifest = signedReleases.manifest(release);
        var name = asset.path("name").asText();
        var url = asset.path("browser_download_url").asText();
        var file = signedReleases.download(url, name);
        try {
            SignedReleases.requireFile(manifest, name, file);
        } catch (AutoUpdateService.UpdateException e) {
            SignedReleases.deleteDownload(file);
            throw e;
        }
        log.info("Update {} downloaded to {} and matches its signed manifest; installing", target.versionDisplay(), file);
        install(file, target.versionDisplay());
        return new AutoUpdateService.UpdateTarget(target.versionDisplay(), url);
    }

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

    static @Nullable JsonNode releaseById(JsonNode releasesRoot, int id) {
        for (var release : releasesRoot) {
            if (release.path("id").asInt() == id) {
                return release;
            }
        }
        return null;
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
    static boolean isNativeImage() {
        return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
    }
}
