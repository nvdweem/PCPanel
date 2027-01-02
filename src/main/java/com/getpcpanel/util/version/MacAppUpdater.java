package com.getpcpanel.util.version;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.SystemUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;

/**
 * macOS self-update: downloads the release's {@code .dmg} for this kind of Mac, copies {@code PCPanel.app} out of it into a
 * new folder beside the running one, lets the two change places and opens the new one once this process has gone.
 *
 * <p>As on the other systems only a file that CI signed gets that far ({@link ReleaseAssets#fetch}). The new app must also
 * start on this Mac before it takes the old one's place, so whatever goes wrong, the app the user has stays as it is.
 *
 * <p>Supported when the native executable runs from an app bundle that this user can replace. Started from the disk image,
 * or from where macOS runs an app that was never moved out of the downloads, the folder is read-only and it isn't.
 * A file PCPanel downloads is not quarantined, so Gatekeeper doesn't ask about the new app. macOS ties the permissions it
 * granted to the app's signature, which is another one in every build, so it can ask for them again.
 */
@Log4j2
@ApplicationScoped
public class MacAppUpdater implements PlatformUpdater {
    private static final String APP = "PCPanel.app";
    static final String EXECUTABLE = "Contents/MacOS/PCPanel";
    private static final Duration TOOL_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration START_TIMEOUT = Duration.ofMinutes(2);
    private static final Pattern MINIMUM_VERSION = Pattern.compile("<key>LSMinimumSystemVersion</key>\\s*<string>([\\d.]+)</string>");

    /**
     * Opens the app {@code $0} once process {@code $1} has gone: until then macOS would only bring that one to the front.
     * {@code set -m} gives the waiting part a process group of its own, as launchd ends the group of a job that exits, which
     * PCPanel is when a LaunchAgent started it.
     */
    private static final String REOPEN = """
            set -m
            (
              tries=0
              while kill -0 "$1" 2>/dev/null; do
                tries=$((tries + 1)); [ $tries -le 300 ] || exit 1
                sleep 0.2
              done
              for try in 1 2 3 4 5; do
                sleep 1
                /usr/bin/open "$0" && exit 0
              done
            ) </dev/null >/dev/null 2>&1 &
            """;

    @Inject ProcessHelper processes;
    @Inject ObjectMapper objectMapper;
    @Inject SaveService save;

    @ConfigProperty(name = "pcpanel.version") String version;
    @ConfigProperty(name = "pcpanel.build") int build;

    @Override
    public boolean isSupported() {
        if (!SystemUtils.IS_OS_MAC || !isNativeImage()) {
            return false;
        }
        var bundle = runningBundle();
        return bundle != null && Files.isWritable(bundle) && Files.isWritable(bundle.getParent());
    }

    @Override
    public AutoUpdateService.UpdateTarget updateToLatest() throws Exception {
        return runUpdate(true);
    }

    @Override
    public AutoUpdateService.UpdateTarget reinstallCurrent() throws Exception {
        return runUpdate(false);
    }

    private synchronized AutoUpdateService.UpdateTarget runUpdate(boolean latest) throws Exception {
        var bundle = runningBundle();
        if (bundle == null) {
            throw new UpdateException("Automatic updates are only available when PCPanel runs from its app, in a folder such as Applications.");
        }
        var target = ReleaseChoice.ask(objectMapper, ReleaseAssets::api, latest, save.get().isCheckForPreReleases(), version, build);
        update(bundle, target, SystemUtils.OS_ARCH, latest ? SemVer.running(version, build) : null, UpdateSource.TRUSTED_KEYS, ReleaseAssets::open);
        log.info("Replaced {} by {}; restarting", bundle, target.release().versionDisplay());

        UpdaterRestart.relaunchAndExit(processes, reopenCommand(bundle, ProcessHandle.current().pid()));
        return new AutoUpdateService.UpdateTarget(target.release().versionDisplay(), "");
    }

    /**
     * Puts the app of {@code target} in the place of {@code bundle}. {@code running} is the version an update may not go
     * below, or null to reinstall. When this throws, {@code bundle} is untouched.
     */
    void update(Path bundle, ReleaseChoice target, String osArch, @Nullable SemVer running, List<String> trustedKeys, ReleaseAssets.Assets assets)
            throws IOException, InterruptedException {
        var wanted = Pattern.compile("PCPanel-[A-Za-z0-9._-]+-" + architecture(osArch) + "\\.dmg").asMatchPredicate();
        var url = ReleaseAssets.find(target.json(), wanted);
        if (url == null) {
            throw new UpdateException("Release " + target.release().versionDisplay() + " has no download for this Mac.");
        }
        var staging = UpdateStaging.create(bundle.getParent(), "its app");
        try {
            var app = staging.resolve(APP);
            var image = staging.resolve(url.substring(url.lastIndexOf('/') + 1));
            try (var dmg = ReleaseAssets.fetch(target.release(), ReleaseAssets.notes(target.json()), URI.create(url), image, trustedKeys, running, assets)) {
                copyApp(dmg.path(), Files.createDirectory(staging.resolve("volume")), app);
            }
            requireStarts(app);
            replace(bundle, app, staging.resolve("previous.app"));
        } finally {
            if (Files.exists(bundle)) { // else the folder holds the only PCPanel there is
                FileUtils.deleteQuietly(staging.toFile());
            }
        }
    }

    private void copyApp(Path dmg, Path volume, Path app) throws IOException, InterruptedException {
        run("open the downloaded disk image", "/usr/bin/hdiutil", "attach", "-nobrowse", "-noautoopen", "-readonly", "-mountpoint", volume.toString(), dmg.toString());
        try {
            run("copy the new version", "/usr/bin/ditto", volume.resolve(APP).toString(), app.toString());
        } finally {
            // Something that looks at every new volume, Spotlight for one, can keep it busy.
            if (!processes.run(TOOL_TIMEOUT, "/usr/bin/hdiutil", "detach", volume.toString()).succeeded()) {
                processes.run(TOOL_TIMEOUT, "/usr/bin/hdiutil", "detach", "-force", volume.toString());
            }
        }
    }

    /** Refuses an app that macOS would not open here, by what it asks for and by running its {@link UpdateSelfTest}. */
    private void requireStarts(Path app) throws IOException, InterruptedException {
        var minimum = MINIMUM_VERSION.matcher(Files.readString(app.resolve("Contents/Info.plist")));
        if (minimum.find()) {
            // Not os.version: macOS tells a program built for an older one another version than its own.
            var own = String.join("", run("read the version of macOS", "/usr/bin/sw_vers", "-productVersion").stdout()).trim();
            if (SemVer.fromName(own).compareTo(SemVer.fromName(minimum.group(1))) < 0) {
                throw new UpdateException("The new version needs macOS " + minimum.group(1) + " or newer, and this Mac has " + own + ", so it was not installed.");
            }
        }
        var result = processes.run(START_TIMEOUT, app.resolve(EXECUTABLE).toString(), UpdateSelfTest.ARG);
        if (!result.succeeded()) {
            log.warn("The new version does not start: {}", result);
            throw new UpdateException("The new version does not start on this Mac, so it was not installed.");
        }
    }

    private static void replace(Path bundle, Path app, Path previous) {
        try {
            Files.move(bundle, previous, StandardCopyOption.ATOMIC_MOVE);
            try {
                Files.move(app, bundle, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(previous, bundle, StandardCopyOption.ATOMIC_MOVE);
                throw e;
            }
        } catch (IOException e) {
            log.warn("Could not replace {}", bundle, e);
            throw new UpdateException("macOS didn't let PCPanel replace " + bundle
                    + ". Allow PCPanel under System Settings → Privacy & Security → App Management and try again.");
        }
    }

    private ProcessHelper.Result run(String what, String... command) throws IOException, InterruptedException {
        var result = processes.run(TOOL_TIMEOUT, command);
        if (!result.succeeded()) {
            log.warn("{} failed: {}", command[0], result);
            throw new UpdateException("PCPanel could not " + what + ", so it was not updated.");
        }
        return result;
    }

    static List<String> reopenCommand(Path bundle, long pid) {
        return List.of("/bin/sh", "-c", REOPEN, bundle.toString(), String.valueOf(pid));
    }

    /** How CI names the kind of Mac in a {@code .dmg}: as {@code uname -m} does. */
    static String architecture(String osArch) {
        return "aarch64".equals(osArch) || "arm64".equals(osArch) ? "arm64" : "x86_64";
    }

    private static @Nullable Path runningBundle() {
        return ProcessHandle.current().info().command().map(Path::of).map(MacAppUpdater::bundleOf).orElse(null);
    }

    /** {@code /Applications/PCPanel.app} for {@code /Applications/PCPanel.app/Contents/MacOS/PCPanel}, or null when it is in no app bundle. */
    static @Nullable Path bundleOf(Path executable) {
        var count = executable.getNameCount();
        if (!executable.isAbsolute() || count < 5 || !executable.getName(count - 4).toString().endsWith(".app")
                || !"Contents".equals(executable.getName(count - 3).toString()) || !"MacOS".equals(executable.getName(count - 2).toString())) {
            return null;
        }
        return executable.getParent().getParent().getParent();
    }

    @SuppressWarnings("AccessOfSystemProperties")
    private static boolean isNativeImage() {
        return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
    }
}
