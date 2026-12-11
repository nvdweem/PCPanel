package com.getpcpanel.util.version;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * macOS self-update: downloads the release's {@code .dmg} for this Mac's architecture, checks it against the signed
 * manifest ({@link DownloadingUpdater}), copies {@code PCPanel.app} out of it next to the running bundle, swaps the two
 * and reopens the app.
 *
 * <p>Supported in the native image when it runs from an {@code .app} bundle whose folder PCPanel can write to
 * ({@code /Applications} for an administrator). The swap is two renames in that folder: the running bundle moves
 * aside, the new one takes its name, and the old one is removed; if the second rename fails the first is undone. The
 * running process keeps its open files, so it shuts down normally. A file downloaded by PCPanel itself carries no
 * quarantine flag, so Gatekeeper does not ask about the new bundle. macOS ties granted permissions (Accessibility,
 * audio recording) to the app's signature, and every build has its own ad-hoc signature, so they are asked again
 * after an update, as after a manual one.
 */
@Log4j2
@ApplicationScoped
public class MacAppUpdater extends DownloadingUpdater {
    private static final Duration TOOL_TIMEOUT = Duration.ofMinutes(5);
    private static final String APP = "PCPanel.app";

    @Inject ProcessHelper processes;

    @Override
    public boolean isSupported() {
        if (!SystemUtils.IS_OS_MAC || !isNativeImage()) {
            return false;
        }
        var bundle = runningBundle();
        return bundle != null && Files.isWritable(bundle.getParent());
    }

    @Override
    Pattern assetPattern() {
        return assetPattern(System.getProperty("os.arch", ""));
    }

    /** {@code PCPanel-<version>-arm64.dmg} on Apple Silicon, {@code -x86_64.dmg} on Intel. */
    static Pattern assetPattern(String osArch) {
        var arch = switch (osArch.toLowerCase(Locale.ROOT)) {
            case "aarch64", "arm64" -> "arm64";
            default -> "x86_64";
        };
        return Pattern.compile("^PCPanel-.*-" + arch + "\\.dmg$");
    }

    @Override
    String unsupportedMessage() {
        return "Automatic updates are only available when PCPanel runs from an app bundle in a folder it can write to, such as Applications.";
    }

    @Override
    void install(Path dmg, String version) throws IOException, InterruptedException {
        var bundle = runningBundle();
        if (bundle == null) {
            throw new AutoUpdateService.UpdateException(unsupportedMessage());
        }
        var folder = bundle.getParent();
        var staged = folder.resolve("." + APP + ".update");
        var previous = folder.resolve("." + APP + ".previous");
        var mount = Files.createTempDirectory("pcpanel-dmg-");
        try {
            deleteTree(staged);
            check(processes.run(TOOL_TIMEOUT, "hdiutil", "attach", "-nobrowse", "-readonly", "-noautoopen", "-mountpoint", mount.toString(), dmg.toString()),
                    "mount the disk image");
            try {
                var source = mount.resolve(APP);
                if (!Files.isRegularFile(source.resolve("Contents/MacOS/PCPanel"))) {
                    throw new AutoUpdateService.UpdateException("The disk image does not contain " + APP + ".");
                }
                check(processes.run(TOOL_TIMEOUT, "ditto", source.toString(), staged.toString()), "copy the new version");
            } finally {
                var detach = processes.run(TOOL_TIMEOUT, "hdiutil", "detach", mount.toString());
                if (!detach.succeeded()) {
                    processes.run(TOOL_TIMEOUT, "hdiutil", "detach", "-force", mount.toString());
                }
            }

            deleteTree(previous);
            Files.move(bundle, previous, StandardCopyOption.ATOMIC_MOVE);
            try {
                Files.move(staged, bundle, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(previous, bundle, StandardCopyOption.ATOMIC_MOVE);
                throw e;
            }
            deleteTree(previous);
        } finally {
            deleteTree(staged);
            Files.deleteIfExists(mount);
            SignedReleases.deleteDownload(dmg);
        }

        log.info("Installed {} at {}; reopening it", version, bundle);
        // open starts the new bundle once this instance has gone (the sleep lets it release its single-instance lock).
        UpdaterRestart.relaunchAndExit(processes, List.of("sh", "-c", "sleep 3; exec open \"$0\"", bundle.toString()));
    }

    /** The {@code .app} bundle the running executable is in, or null when it is not in one. */
    private static @Nullable Path runningBundle() {
        return ProcessHandle.current().info().command().map(Path::of).map(MacAppUpdater::bundleOf).orElse(null);
    }

    /** {@code /Applications/PCPanel.app} for {@code /Applications/PCPanel.app/Contents/MacOS/PCPanel}. */
    static @Nullable Path bundleOf(Path executable) {
        var macOs = executable.toAbsolutePath().getParent();
        var contents = macOs == null ? null : macOs.getParent();
        var bundle = contents == null ? null : contents.getParent();
        if (bundle == null || bundle.getParent() == null || !"MacOS".equals(macOs.getFileName().toString())
                || !"Contents".equals(contents.getFileName().toString()) || !bundle.getFileName().toString().endsWith(".app")) {
            return null;
        }
        return bundle;
    }

    private static void check(ProcessHelper.Result result, String what) {
        if (!result.succeeded()) {
            var detail = result.stderr().isEmpty() ? "exit code " + result.exitCode() : String.join(" ", result.stderr()).trim();
            throw new AutoUpdateService.UpdateException("Could not " + what + " (" + detail + ").");
        }
    }

    private static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(path)) {
            for (var p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
