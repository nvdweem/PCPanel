package com.getpcpanel.util.version;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.os.ProgramFiles;
import com.getpcpanel.util.version.Version.SemVer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;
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
 * checked file stays open ({@link UpdateFile}), so nothing can replace it before it runs.
 */
@Log4j2
@ApplicationScoped
public class WindowsInstallerUpdater implements PlatformUpdater {
    // Inno Setup silent-install switches: no UI, no message boxes, don't reboot. /UPDATE=1 is our own
    // switch that tells the script to relaunch the app after a silent update (its [Run] "Launch now"
    // entry is skipifsilent and would otherwise not fire).
    private static final String[] SILENT_INSTALL_ARGS = { "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/UPDATE=1" };
    /**
     * The installer's record of an install for all users, which only administrators can write. Keep the GUID in sync with
     * the {@code AppId} in {@code packaging/windows/pcpanel.iss}.
     */
    private static final String UNINSTALL_KEY = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\{9421bff0-3840-414c-8563-407fbcd1d04d}_is1";
    // The Windows installer asset produced by CI is named "PCPanel-<version>-setup.exe".
    static final Pattern SETUP_ASSET = Pattern.compile("(?i)^pcpanel-.*setup\\.exe$");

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
    private final List<UpdateFile> started = new ArrayList<>();

    /** The release to install, the address of its installer and its release notes, which hold the signed manifest. */
    record Download(Version release, String installerUrl, String notes) {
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

    /** The release to install and its Windows installer; {@code latest} updates, otherwise the running version is reinstalled. */
    private Download resolveTarget(boolean latest) throws IOException, InterruptedException {
        if (!isSupported()) {
            throw new AutoUpdateService.UpdateException("Automatic updates are only available on an installed Windows build.");
        }
        var target = ReleaseChoice.ask(objectMapper, ReleaseAssets::api, latest, save.get().isCheckForPreReleases(), version, build);
        var installerUrl = ReleaseAssets.find(target.json(), name -> SETUP_ASSET.matcher(name).matches());
        if (installerUrl == null) {
            throw new AutoUpdateService.UpdateException("Release " + target.release().versionDisplay() + " has no Windows installer to download.");
        }
        return new Download(target.release(), installerUrl, ReleaseAssets.notes(target.json()));
    }

    /** {@code running} is the version an update may not go below, or null to reinstall. */
    private synchronized AutoUpdateService.UpdateTarget performUpdate(Download target, @Nullable SemVer running) throws IOException, InterruptedException {
        leftovers(installFolder()).forEach(FileUtils::deleteQuietly);
        var folder = createDownloadFolder(installFolder());
        UpdateFile installer = null;
        try {
            installer = fetchInstaller(target, UpdateSource.TRUSTED_KEYS, running, folder, ReleaseAssets::open);
            log.info("Update {} downloaded to {}; launching the silent installer", target.release().versionDisplay(), installer.path());

            var mode = installMode(ProcessHandle.current().info().command().orElse(""), ProgramFiles.folders(), allUsersFolder());
            var command = installCommand(installer.path(), mode);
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
    static UpdateFile fetchInstaller(Download target, List<String> trustedKeys, @Nullable SemVer running, Path folder, ReleaseAssets.Assets assets) throws IOException, InterruptedException {
        var url = URI.create(target.installerUrl());
        var path = folder.resolve(installerName(url));
        var expected = trustedKeys.isEmpty() ? null : signedInstaller(target, trustedKeys, running, path.getFileName().toString());
        UpdateFile file = null;
        try {
            try (var in = assets.open(url); var out = Files.newOutputStream(path)) {
                // One byte more than expected is enough to see that it is another file.
                IOUtils.copyLarge(in, out, 0, expected == null ? Long.MAX_VALUE : expected.size() + 1);
            }
            file = UpdateFile.open(path);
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
    private static UpdateManifest.SignedFile signedInstaller(Download target, List<String> trustedKeys, @Nullable SemVer running, String name) {
        return ReleaseAssets.manifest(target.release(), target.notes(), trustedKeys, running)
                            .file(name);
    }

    static List<String> installCommand(Path installer, String mode) {
        return StreamEx.of(installer.toString()).append(SILENT_INSTALL_ARGS).append(mode).toList();
    }

    /**
     * The kind of install {@code exe} is part of, as the installer's switch for it. Left to find out by itself, the installer
     * goes by a registry key of the user, where any program can make an install for all users look like the user's own, in a
     * folder of its choice.
     */
    static String installMode(String exe, List<String> programFiles, @Nullable String allUsersFolder) {
        var allUsers = ProgramFiles.contains(programFiles, exe) || StringUtils.isNotBlank(allUsersFolder) && ProgramFiles.contains(List.of(allUsersFolder), exe);
        return allUsers ? "/ALLUSERS" : "/CURRENTUSER";
    }

    /** Where PCPanel is installed for all users, or null when it isn't. */
    private static @Nullable String allUsersFolder() {
        return Advapi32Util.registryValueExists(WinReg.HKEY_LOCAL_MACHINE, UNINSTALL_KEY, "InstallLocation")
                ? Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, UNINSTALL_KEY, "InstallLocation") : null;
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
        return SemVer.running(version, build);
    }

    @SuppressWarnings("AccessOfSystemProperties")
    private static boolean isNativeImage() {
        return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
    }
}
