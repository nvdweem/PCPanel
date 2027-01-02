package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

import jakarta.enterprise.inject.Vetoed;

/** The app the user has only gives way to one that was signed, is complete and starts on this Mac. */
@DisabledOnOs(OS.WINDOWS)
class MacAppUpdaterTest {
    private static final String DMG = "PCPanel-3.0.12-arm64.dmg";
    private static final byte[] IMAGE = "the disk image".getBytes(StandardCharsets.UTF_8);
    private static final SemVer OLDER = SemVer.fromName("3.0-SNAPSHOT").withBuild(11);

    @TempDir Path folder;
    private Path bundle;
    private SignedRelease release;
    private byte[] download;
    private boolean downloaded;
    private FakeMac mac;
    private MacAppUpdater updater;

    @BeforeEach
    void install() throws Exception {
        bundle = folder.resolve("My PCPanel.app");
        writeApp(bundle, "old", "12.0");
        release = new SignedRelease(DMG, IMAGE);
        download = IMAGE;
        downloaded = false;
        mac = new FakeMac();
        updater = new MacAppUpdater();
        updater.processes = mac;
    }

    @Test
    void aSignedAppTakesThePlaceOfTheOldOne() throws Exception {
        update(OLDER);
        assertInstalled("new");
        assertFalse(mac.mounted);
    }

    @Test
    void anotherDiskImageThanTheSignedOneIsNotOpened() {
        download = "the Disk image".getBytes(StandardCharsets.UTF_8);
        assertRefused("damaged or was changed", OLDER);
        assertEquals(List.of(), mac.ran);
    }

    @Test
    void whatCannotBeInstalledIsNotDownloaded() throws Exception {
        assertRefused("older than", SemVer.fromName("3.0-SNAPSHOT").withBuild(13));
        release.sign("3.0.9", DMG, IMAGE);
        assertRefused("another release", OLDER);
        release.sign("3.0.12", "PCPanel-3.0.12-x86_64.dmg", IMAGE);
        assertRefused("not part of the signed update", OLDER);
        release.unsign();
        assertRefused("not signed for automatic updates", OLDER);
        assertFalse(downloaded);
    }

    @Test
    void aReleaseWithoutADownloadForThisKindOfMacIsRefused() {
        var refusal = assertThrows(UpdateException.class, () -> updater.update(bundle, release.choice(), "x86_64", OLDER, release.trusted(), url -> new ByteArrayInputStream(IMAGE)));
        assertTrue(refusal.getMessage().contains("no download for this Mac"), refusal.getMessage());
        assertInstalled("old");
    }

    @Test
    void anAppThatDoesNotStartIsNotInstalled() {
        mac.starts = false;
        assertRefused("does not start on this Mac", OLDER);
    }

    @Test
    void anAppForANewerMacosIsNotInstalled() throws Exception {
        mac.needs = "26.1";
        assertRefused("needs macOS 26.1 or newer, and this Mac has 15.7.2", OLDER);
        mac.needs = "15.7";
        update(OLDER);
        assertInstalled("new");
    }

    @Test
    void aToolThatFailsLeavesTheAppAsItIs() {
        for (var tool : List.of("attach", "ditto", "sw_vers")) {
            mac.fails = tool;
            assertRefused("was not updated", OLDER);
            assertFalse(mac.mounted, tool);
        }
    }

    @Test
    void aBusyDiskImageIsClosedAnyway() throws Exception {
        mac.busy = true;
        update(OLDER);
        assertInstalled("new");
        assertFalse(mac.mounted);
    }

    @Test
    void anAppThatMacosProtectsStaysInPlace() throws Exception {
        mac.beforeStart = () -> Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse("root".equals(System.getProperty("user.name")), "root writes everywhere");
            var refusal = assertThrows(UpdateException.class, () -> update(OLDER));
            assertTrue(refusal.getMessage().contains("App Management"), refusal.getMessage());
            assertEquals("old", Files.readString(bundle.resolve("Contents/version")));
        } finally {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void anAppThatCannotBeMovedIntoPlaceGivesTheOldOneBack() {
        mac.beforeMove = true;
        assertRefused("App Management", OLDER);
    }

    @Test
    void reinstallingMayTakeAnOlderBuildAndClearsWhatAnInterruptedUpdateLeft() throws Exception {
        Files.writeString(Files.createDirectory(folder.resolve(UpdateStaging.PREFIX + "123")).resolve("x"), "x");
        update(null);
        assertInstalled("new");
    }

    @Test
    void theAppIsFoundFromItsExecutable() {
        assertEquals(Path.of("/Applications/PCPanel.app"), MacAppUpdater.bundleOf(Path.of("/Applications/PCPanel.app/Contents/MacOS/PCPanel")));
        assertNull(MacAppUpdater.bundleOf(Path.of("/Users/me/target/PCPanel-runner")));
        assertNull(MacAppUpdater.bundleOf(Path.of("/PCPanel")));
        assertNull(MacAppUpdater.bundleOf(Path.of("/Applications/PCPanel/Contents/MacOS/PCPanel")));
    }

    @Test
    void theDownloadIsTheOneForThisKindOfMac() {
        assertEquals("arm64", MacAppUpdater.architecture("aarch64"));
        assertEquals("x86_64", MacAppUpdater.architecture("x86_64"));
        assertEquals("x86_64", MacAppUpdater.architecture("amd64"));
    }

    private void update(@Nullable SemVer running) throws Exception {
        updater.update(bundle, release.choice(), "aarch64", running, release.trusted(), url -> {
            downloaded = true;
            return new ByteArrayInputStream(download);
        });
    }

    private void assertRefused(String reason, @Nullable SemVer running) {
        var refusal = assertThrows(UpdateException.class, () -> update(running));
        assertTrue(refusal.getMessage().contains(reason), refusal.getMessage());
        assertInstalled("old");
    }

    /** The app is {@code version}, and nothing of the update is left beside it. */
    private void assertInstalled(String version) {
        try (var files = Files.list(folder)) {
            assertEquals(version, Files.readString(bundle.resolve("Contents/version")));
            assertEquals(List.of(bundle), files.toList());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static void writeApp(Path app, String version, String minimum) throws IOException {
        Files.createDirectories(app.resolve("Contents/MacOS"));
        Files.writeString(app.resolve("Contents/version"), version);
        Files.writeString(app.resolve("Contents/Info.plist"), "<dict>\n  <key>LSMinimumSystemVersion</key><string>" + minimum + "</string>\n</dict>");
        Files.writeString(app.resolve(MacAppUpdater.EXECUTABLE), version);
    }

    private interface Step {
        void run() throws IOException;
    }

    /** macOS' own tools, and the new app when it is asked to check itself. */
    @Vetoed
    private static final class FakeMac extends ProcessHelper {
        private final List<String> ran = new ArrayList<>();
        private String needs = "12.0";
        private String fails = "";
        private boolean starts = true;
        private boolean busy;
        private boolean mounted;
        private boolean beforeMove;
        private Step beforeStart = () -> { };

        @Override
        public Result run(Duration timeout, Map<String, String> env, String... command) throws IOException {
            var tool = Path.of(command[0]).getFileName().toString();
            var what = "hdiutil".equals(tool) ? command[1] : tool;
            ran.add(what);
            if (fails.equals(what)) {
                return new Result(false, 1, List.of(), List.of(what + " failed"));
            }
            switch (what) {
                case "attach" -> {
                    assertEquals("the disk image", Files.readString(Path.of(command[command.length - 1])));
                    writeApp(Path.of(command[command.length - 2]).resolve("PCPanel.app"), "new", needs);
                    mounted = true;
                }
                case "ditto" -> {
                    assertTrue(Files.isDirectory(Path.of(command[1])));
                    writeApp(Path.of(command[2]), "new", needs);
                }
                case "detach" -> {
                    if (busy && !"-force".equals(command[2])) {
                        return new Result(false, 16, List.of(), List.of("Resource busy"));
                    }
                    mounted = false;
                }
                case "sw_vers" -> {
                    return new Result(false, 0, List.of("15.7.2"), List.of());
                }
                case "PCPanel" -> {
                    assertEquals(UpdateSelfTest.ARG, command[1]);
                    beforeStart.run();
                    if (beforeMove) { // gone by the time it is moved
                        var app = Path.of(command[0]).getParent().getParent().getParent();
                        Files.move(app, app.resolveSibling("elsewhere"));
                    }
                    return new Result(false, starts ? 0 : 1, List.of(), List.of());
                }
                default -> throw new AssertionError("unexpected " + List.of(command));
            }
            return new Result(false, 0, List.of(), List.of());
        }
    }
}
