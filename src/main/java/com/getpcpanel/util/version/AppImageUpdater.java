package com.getpcpanel.util.version;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.annotation.Nullable;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;

/**
 * Linux AppImage self-update. Copies our own {@code $APPIMAGE} into a new folder beside it and runs the bundled
 * {@code appimageupdatetool} on the copy; the tool reads the zsync update-information baked into the AppImage at build time
 * and pulls only the changed blocks from the release it points at. The result then takes the AppImage's place and is
 * relaunched.
 *
 * <p>Only an AppImage that CI signed gets that far: the release's {@link UpdateManifest} must carry a signature by one of
 * {@link UpdateSource#TRUSTED_KEYS} and name this release, a version that is no step back and the exact file. Until then
 * only the copy was touched, so whatever goes wrong, the AppImage the user has stays as it is.
 *
 * <p>Supported only when running as an AppImage — the runtime exports {@code $APPIMAGE} as the absolute
 * path of the outer {@code .AppImage} — and only when {@code appimageupdatetool} is bundled next to our
 * binary (the {@code .deb}/dev runs are not AppImages, so they fall back to the download link).
 * {@code reinstallCurrent()} runs the exact same path so the mechanism can be smoke-tested from the debug
 * page without a newer release existing (zsync finds every block locally and we just relaunch).
 */
@Log4j2
@ApplicationScoped
public class AppImageUpdater implements PlatformUpdater {
    // appimageupdatetool is itself distributed as an AppImage; bundled next to our binary and run with
    // APPIMAGE_EXTRACT_AND_RUN so it needs no FUSE on the user's machine.
    private static final String TOOL = "appimageupdatetool-x86_64.AppImage";
    /** The folder an update is prepared in, beside the AppImage so that moving the result into place is one step. */
    static final String STAGING_PREFIX = ".pcpanel-update-";

    @Inject ProcessHelper processes;
    @Inject ObjectMapper objectMapper;

    @ConfigProperty(name = "pcpanel.version") String version;
    @ConfigProperty(name = "pcpanel.build") int build;

    @Override
    public boolean isSupported() {
        var appImage = System.getenv("APPIMAGE");
        return StringUtils.isNotBlank(appImage) && Files.isRegularFile(Path.of(appImage)) && tool() != null;
    }

    @Override
    public AutoUpdateService.UpdateTarget updateToLatest() throws Exception {
        return runUpdate(true);
    }

    @Override
    public AutoUpdateService.UpdateTarget reinstallCurrent() throws Exception {
        return runUpdate(false);
    }

    private synchronized AutoUpdateService.UpdateTarget runUpdate(boolean onlyWhenChanged) throws Exception {
        var appImage = System.getenv("APPIMAGE");
        var tool = tool();
        if (StringUtils.isBlank(appImage) || tool == null) {
            throw new UpdateException("AppImage self-update is only available when running as an AppImage.");
        }

        var running = onlyWhenChanged ? SemVer.running(version, build) : null;
        var updated = update(Path.of(appImage), tool, running, UpdateSource.TRUSTED_KEYS, ReleaseAssets::api, ReleaseAssets::open);

        // sh -c 'sleep 3; exec "$0"' <appimage> — $0 is the updated file; exec replaces the shell with it.
        UpdaterRestart.relaunchAndExit(processes, List.of("sh", "-c", "sleep 3; exec \"$0\"", appImage));
        return new AutoUpdateService.UpdateTarget(updated, "");
    }

    /**
     * Puts the newest AppImage of its own channel in the place of {@code appImage} and returns its version for display.
     * {@code running} is the version an update may not go below, or null to reinstall, which also accepts that there is
     * nothing newer. Without {@code trustedKeys} the new file is taken as it comes. When this throws, {@code appImage} is untouched.
     */
    String update(Path appImage, String tool, @Nullable SemVer running, List<String> trustedKeys, ReleaseAssets.Api api, ReleaseAssets.Assets assets)
            throws IOException, InterruptedException {
        var file = appImage.toRealPath(); // a link to the AppImage stays one
        // First, so an update that would be refused anyway is not downloaded.
        var expected = trustedKeys.isEmpty() ? null : signedAppImage(AppImageUpdateInfo.read(file), running, trustedKeys, api, assets);
        var staging = createStaging(file.getParent());
        try {
            var copy = staging.resolve(file.getFileName());
            Files.copy(file, copy, StandardCopyOption.COPY_ATTRIBUTES);
            var before = identity(copy);
            runTool(tool, copy);
            if (before.equals(identity(copy))) {
                // Already up to date as far as its zsync channel goes. Relaunching after an update would only have the new
                // instance find the same newer release and update again, in a loop.
                if (running != null) {
                    log.warn("The AppImage updater found nothing newer for {}; not relaunching", file);
                    throw new UpdateException("The AppImage updater found no update for this AppImage, so PCPanel was not restarted.");
                }
            } else {
                if (expected != null) {
                    try (var update = UpdateFile.open(copy)) {
                        update.require(expected.file());
                    }
                }
                Files.setPosixFilePermissions(copy, Files.getPosixFilePermissions(file));
                Files.move(copy, file, StandardCopyOption.ATOMIC_MOVE);
            }
            return expected == null ? "the latest version" : expected.release().versionDisplay();
        } finally {
            FileUtils.deleteQuietly(staging.toFile());
        }
    }

    private record Expected(Version release, UpdateManifest.SignedFile file) {
    }

    /**
     * What is signed about the AppImage of the release the tool is about to update from: the one its baked-in tag names,
     * looked up as the tool does it ({@code latest} is GitHub's newest release that is no pre-release). When a new build is
     * published between this and the tool's own look, the tool brings another file than this one, and it is refused.
     */
    private Expected signedAppImage(AppImageUpdateInfo source, @Nullable SemVer running, List<String> trustedKeys, ReleaseAssets.Api api, ReleaseAssets.Assets assets)
            throws IOException, InterruptedException {
        if (!UpdateSource.GITHUB_REPO.equalsIgnoreCase(source.repo())) {
            throw new UpdateException("This AppImage gets its updates from " + source.repo() + " instead of " + UpdateSource.GITHUB_REPO + ", so it was not updated.");
        }
        var json = objectMapper.readTree(api.get("latest".equals(source.tag()) ? "/latest" : "/tags/" + source.tag()));
        var release = objectMapper.treeToValue(json, Version.class);
        var manifest = ReleaseAssets.manifest(release, ReleaseAssets.find(json, UpdateManifest.FILE_NAME::equals),
                ReleaseAssets.find(json, UpdateManifest.SIGNATURE_NAME::equals), trustedKeys, running, assets);
        return new Expected(release, manifest.file("PCPanel-" + manifest.version() + "-x86_64.AppImage", release.tag_name()));
    }

    private void runTool(String tool, Path copy) throws IOException, InterruptedException {
        log.info("Updating a copy of the AppImage, {}, via {}", copy, tool);
        // -O overwrites the given file in place (the default writes a new file and leaves it untouched).
        var result = processes.run(UPDATE_TIMEOUT, Map.of("APPIMAGE_EXTRACT_AND_RUN", "1"), tool, "-O", copy.toString());
        if (result.timedOut()) {
            throw new UpdateException("The AppImage updater did not finish within " + UPDATE_TIMEOUT.toMinutes() + " minutes.");
        }
        if (result.exitCode() != 0) {
            throw new UpdateException("The AppImage updater exited with code " + result.exitCode() + ".");
        }
    }

    /** A new folder in {@code folder} that only this user can open. Clears what an update that was cut short left there. */
    private static Path createStaging(Path folder) {
        var leftovers = folder.toFile().listFiles(file -> file.getName().startsWith(STAGING_PREFIX) && file.isDirectory());
        for (var leftover : leftovers == null ? new File[0] : leftovers) {
            FileUtils.deleteQuietly(leftover);
        }
        try {
            return Files.createTempDirectory(folder, STAGING_PREFIX);
        } catch (IOException e) {
            log.warn("Could not create a folder in {}", folder, e);
            throw new UpdateException("PCPanel can't write to " + folder + ", where its AppImage is, so it was not updated.");
        }
    }

    /** The file's inode, size and modification time: an in-place update changes them, an up-to-date run does not. */
    private static List<Object> identity(Path file) throws IOException {
        var attributes = Files.readAttributes(file, BasicFileAttributes.class);
        return Arrays.asList(attributes.fileKey(), attributes.size(), attributes.lastModifiedTime());
    }

    /** The bundled appimageupdatetool next to our own executable, or null when it is not present. */
    private static String tool() {
        return ProcessHandle.current().info().command()
                            .map(Path::of).map(Path::getParent).filter(Objects::nonNull)
                            .map(dir -> dir.resolve(TOOL))
                            .filter(Files::isExecutable)
                            .map(Path::toString)
                            .orElse(null);
    }
}
