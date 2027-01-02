package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.getpcpanel.util.version.Version.SemVer;

/**
 * {@link MacAppUpdater} with macOS' own tools and a small app: a real disk image, and the app opened again once a process
 * has gone. Runs with {@code -Dpcpanel.mactest=true}, in the macOS native tests workflow.
 */
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.mactest", matches = "true")
class MacAppUpdaterMacTest {
    private static final SemVer OLDER = SemVer.fromName("3.0-SNAPSHOT").withBuild(11);

    @TempDir Path temp;
    private Path bundle;
    private MacAppUpdater updater;

    @BeforeEach
    void install() throws Exception {
        bundle = Files.createDirectory(temp.toRealPath().resolve("Applications")).resolve("PCPanel.app");
        writeApp(bundle, "old", "12.0", 0);
        updater = new MacAppUpdater();
        updater.processes = new ProcessHelper();
    }

    @Test
    void theAppFromTheDiskImageIsInstalledAndOpened() throws Exception {
        update("12.0", 0);
        assertInstalled("new");
        run("codesign", "--verify", "--deep", "--strict", bundle.toString());

        var running = new ProcessBuilder("sleep", "4").start();
        new ProcessHelper().launch(MacAppUpdater.reopenCommand(bundle, running.pid()).toArray(String[]::new));
        Thread.sleep(2000);
        assertTrue(running.isAlive());
        assertFalse(Files.exists(opened()), "opened while the old one was still running");
        for (var i = 0; i < 300 && !Files.exists(opened()); i++) {
            Thread.sleep(200);
        }
        assertEquals("new", Files.readString(opened()).trim());
        assertFalse(running.isAlive());
    }

    @Test
    void anAppThatWouldNotOpenHereIsNotInstalled() throws Exception {
        assertRefused("does not start", "12.0", 1);
        assertRefused("needs macOS 99.0", "99.0", 0);
    }

    private void assertRefused(String reason, String minimum, int selfTest) {
        var refusal = assertThrows(UpdateException.class, () -> update(minimum, selfTest));
        assertTrue(refusal.getMessage().contains(reason), refusal.getMessage());
        assertInstalled("old");
    }

    private void update(String minimum, int selfTest) throws Exception {
        var source = Files.createTempDirectory(temp, "source");
        writeApp(source.resolve("PCPanel.app"), "new", minimum, selfTest);
        var dmg = temp.resolve("PCPanel-3.0.12-arm64.dmg");
        for (var attempt = 1; !succeeds("hdiutil", "create", "-volname", "PCPanel", "-srcfolder", source.toString(), "-ov", "-format", "UDZO", dmg.toString()); attempt++) {
            assertTrue(attempt < 5, "hdiutil can't make the disk image");
            Thread.sleep(attempt * 2000L);
        }
        var release = new SignedRelease(dmg.getFileName().toString(), Files.readAllBytes(dmg));
        updater.update(bundle, release.choice(), "aarch64", OLDER, release.trusted(), url -> open(dmg));
    }

    private static InputStream open(Path dmg) throws IOException {
        return Files.newInputStream(dmg);
    }

    private void assertInstalled(String version) {
        try (var files = Files.list(bundle.getParent())) {
            assertEquals(List.of(bundle), files.toList());
            assertTrue(Files.readString(bundle.resolve(MacAppUpdater.EXECUTABLE)).contains("echo " + version));
            assertFalse(output("hdiutil", "info").contains(UpdateStaging.PREFIX), "the disk image is still open");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private Path opened() {
        return temp.resolve("opened");
    }

    /** An app that says which one it is when it is opened, and answers the self-test with {@code selfTest}. */
    private void writeApp(Path app, String version, String minimum, int selfTest) throws Exception {
        Files.createDirectories(app.resolve("Contents/MacOS"));
        Files.writeString(app.resolve("Contents/Info.plist"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                <plist version="1.0">
                <dict>
                  <key>CFBundleIdentifier</key><string>com.getpcpanel.test.update</string>
                  <key>CFBundleName</key><string>PCPanel</string>
                  <key>CFBundleExecutable</key><string>PCPanel</string>
                  <key>CFBundlePackageType</key><string>APPL</string>
                  <key>LSMinimumSystemVersion</key><string>%s</string>
                  <key>LSUIElement</key><true/>
                </dict>
                </plist>
                """.formatted(minimum));
        var executable = app.resolve(MacAppUpdater.EXECUTABLE);
        Files.writeString(executable, "#!/bin/sh\nif [ \"$1\" = updateselftest ]; then exit %d; fi\necho %s > '%s'\n".formatted(selfTest, version, opened()));
        assertTrue(executable.toFile().setExecutable(true));
        run("codesign", "--force", "--sign", "-", app.toString());
    }

    private static void run(String... command) throws Exception {
        assertTrue(succeeds(command), String.join(" ", command));
    }

    private static boolean succeeds(String... command) throws Exception {
        var process = new ProcessBuilder(command).inheritIO().start();
        return process.waitFor(2, TimeUnit.MINUTES) && process.exitValue() == 0;
    }

    private static String output(String... command) throws Exception {
        var process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        return new String(process.getInputStream().readAllBytes());
    }
}
