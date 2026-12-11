package com.getpcpanel.util.version;

import java.io.IOException;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Windows self-update: downloads a GitHub release's Inno Setup installer and runs it silently, so the
 * user gets a one-click "Update &amp; restart" instead of downloading and clicking through the installer
 * by hand. The installer runs only when the release's signed manifest lists exactly its content
 * ({@link DownloadingUpdater}); which certificate signed the installer plays no part, so the code-signing
 * certificate can change without touching updates.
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
public class WindowsInstallerUpdater extends DownloadingUpdater {
    // Inno Setup silent-install switches: no UI, no message boxes, don't reboot. /UPDATE=1 is our own
    // switch that tells the script to relaunch the app after a silent update (its [Run] "Launch now"
    // entry is skipifsilent and would otherwise not fire).
    private static final String[] SILENT_INSTALL_ARGS = { "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/UPDATE=1" };
    // The Windows installer asset produced by CI is named "PCPanel-<version>-setup.exe".
    static final Pattern SETUP_ASSET = Pattern.compile("(?i)^pcpanel-.*setup\\.exe$");

    @Inject ProcessHelper processes;

    /** True only where an unattended installer update can run: a Windows native-image install. */
    @Override
    public boolean isSupported() {
        return SystemUtils.IS_OS_WINDOWS && isNativeImage();
    }

    @Override
    Pattern assetPattern() {
        return SETUP_ASSET;
    }

    @Override
    String unsupportedMessage() {
        return "Automatic updates are only available on an installed Windows build.";
    }

    @Override
    void install(Path installer, String version) throws IOException {
        // Not deleted afterwards: the installer runs from this file and closes us moments later, so deleting it on
        // shutdown could race the installer still reading it. The OS cleans %TEMP% instead.
        var command = StreamEx.of(installer.toString()).append(SILENT_INSTALL_ARGS).toList();
        // Start detached: the installer must outlive this process, which it closes (WM_CLOSE) and then
        // relaunches. We do not wait for it.
        log.info("Launching the silent installer for {}", version);
        processes.launch(installer.getParent().toFile(), command.toArray(String[]::new));
    }
}
