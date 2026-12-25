package com.getpcpanel.platform.autostart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.platform.autostart.LinuxAutostart.Launch;
import com.getpcpanel.rest.model.dto.AutostartStateDto;

class LinuxAutostartTest {
    private static final Launch FLATPAK = Launch.flatpak("com.getpcpanel.PCPanel");

    @TempDir Path temp;
    private Path dir;
    private Path entry;

    @BeforeEach
    void setUp() throws IOException {
        dir = Files.createTempDirectory(temp, "config").resolve("autostart");
        entry = dir.resolve("com.getpcpanel.PCPanel.desktop");
    }

    private LinuxAutostart autostart(Launch launch) {
        return new LinuxAutostart(dir, Optional.of(launch));
    }

    @Test
    void aBuildThatCannotBeRegisteredRefusesChanges() {
        var autostart = new LinuxAutostart(dir, Optional.empty());
        assertEquals(new AutostartStateDto(false, false, false), autostart.state());
        assertThrows(Autostart.AutostartException.class, () -> autostart.set(true));
        assertFalse(Files.exists(dir));
    }

    @Test
    void enablingCreatesTheFolderAndStartsTheFlatpakQuietly() throws IOException {
        autostart(FLATPAK).set(true);
        assertTrue(Files.readAllLines(entry).contains("Exec=flatpak run com.getpcpanel.PCPanel quiet"));
        assertEquals(new AutostartStateDto(true, true, false), autostart(FLATPAK).state());
    }

    @Test
    void disablingRemovesOurEntryAndAHandWrittenOne() throws IOException {
        autostart(FLATPAK).set(true);
        var handWritten = Files.writeString(dir.resolve("pcpanel.desktop"), "[Desktop Entry]\nExec=pcpanel quiet\n");
        autostart(FLATPAK).set(false);
        assertFalse(Files.exists(entry));
        assertFalse(Files.exists(handWritten));
        assertFalse(autostart(FLATPAK).state().enabled());
        autostart(FLATPAK).set(false);
    }

    @Test
    void aHandWrittenEntryCountsAndIsReplacedByOurs() throws IOException {
        Files.createDirectories(dir);
        var handWritten = Files.writeString(dir.resolve("pcpanel.desktop"), "[Desktop Entry]\nExec=pcpanel quiet\n");
        assertTrue(autostart(FLATPAK).state().enabled());
        autostart(FLATPAK).set(true);
        assertFalse(Files.exists(handWritten));
        assertTrue(Files.exists(entry));
    }

    @Test
    void anEntrySwitchedOffByTheDesktopIsOff() throws IOException {
        Files.createDirectories(dir);
        Files.writeString(entry, "[Desktop Entry]\nExec=x\nHidden=true\n");
        assertFalse(autostart(FLATPAK).state().enabled());
        Files.writeString(entry, "[Desktop Entry]\nExec=x\nX-GNOME-Autostart-enabled=false\n");
        assertFalse(autostart(FLATPAK).state().enabled());
    }

    @Test
    void aMovedAppImageIsFollowed() throws IOException {
        var old = Files.createFile(temp.resolve("old.AppImage"));
        autostart(Launch.file(old.toString())).set(true);
        Files.delete(old);

        autostart(Launch.file("/apps/PC Panel.AppImage")).onStart(null);
        assertTrue(Files.readString(entry).contains("Exec=\"/apps/PC Panel.AppImage\" quiet\n"));
    }

    @Test
    void anotherInstallThatStillExistsKeepsTheEntry() throws IOException {
        var other = Files.createFile(temp.resolve("other.AppImage"));
        autostart(Launch.file(other.toString())).set(true);
        var before = Files.readString(entry);
        autostart(Launch.file("/apps/PCPanel.AppImage")).onStart(null);
        assertEquals(before, Files.readString(entry));
    }

    @Test
    void startingUpRegistersNothing() {
        autostart(Launch.file("/apps/PCPanel.AppImage")).onStart(null);
        assertFalse(Files.exists(entry));
    }

    @Test
    void execPathsAreEscaped() {
        assertEquals("\"/a b/100%%.AppImage\"", LinuxAutostart.quote("/a b/100%.AppImage"));
        assertEquals("\"/a\\\\$b\"", LinuxAutostart.quote("/a$b"));
        assertEquals("\"/a\\\\\\\\b\"", LinuxAutostart.quote("/a\\b"));
    }

    @Test
    void theFolderIsTheHosts() {
        assertEquals(Path.of("/home/jane/.config/autostart"), LinuxAutostart.autostartDir(Map.of("HOME", "/home/jane")));
        assertEquals(Path.of("/cfg/autostart"), LinuxAutostart.autostartDir(Map.of("HOME", "/home/jane", "XDG_CONFIG_HOME", "/cfg")));
        var sandbox = Map.of("HOME", "/home/jane", "FLATPAK_ID", "com.getpcpanel.PCPanel", "XDG_CONFIG_HOME", "/home/jane/.var/app/x/config");
        assertEquals(Path.of("/home/jane/.config/autostart"), LinuxAutostart.autostartDir(sandbox));
    }

    @Test
    void onlyOurOwnAppImageIsUsed() {
        var env = Map.of("APPIMAGE", "/apps/PCPanel.AppImage", "APPDIR", "/tmp/.mount_PCP");
        assertEquals("/apps/PCPanel.AppImage", LinuxAutostart.startedFile("/tmp/.mount_PCP/usr/bin/PCPanel", env));
        assertEquals("/opt/pcpanel/PCPanel", LinuxAutostart.startedFile("/opt/pcpanel/PCPanel", env));
    }

    @Test
    void theFlatpakNeedsTheFolderGrant() {
        assertTrue(LinuxAutostart.grantsAutostart(List.of("[Context]", "filesystems=xdg-run/hypr:ro;xdg-config/autostart:create;")));
        assertFalse(LinuxAutostart.grantsAutostart(List.of("[Context]", "filesystems=xdg-run/hypr:ro;")));
    }
}
