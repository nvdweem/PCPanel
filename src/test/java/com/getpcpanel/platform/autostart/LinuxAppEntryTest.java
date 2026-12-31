package com.getpcpanel.platform.autostart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LinuxAppEntryTest {
    private static final String FILE = "applications/com.getpcpanel.PCPanel.desktop";
    @TempDir Path temp;
    private Path user;
    private Path system;

    @BeforeEach
    void setUp() throws IOException {
        user = Files.createTempDirectory(temp, "user");
        system = Files.createTempDirectory(temp, "system");
    }

    private List<String> ensure(String executable) throws IOException {
        LinuxAppEntry.ensure(user, List.of(system), executable);
        return Files.readAllLines(user.resolve(FILE));
    }

    @Test
    void followsAnExecutableThatMoved() throws IOException {
        assertTrue(ensure("/home/me/PCPanel.AppImage").contains("X-PCPanel-Executable=/home/me/PCPanel.AppImage"));
        var lines = ensure("/home/me/apps/PCPanel.AppImage");
        assertTrue(lines.contains("X-PCPanel-Executable=/home/me/apps/PCPanel.AppImage"));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Exec=") && line.contains("/home/me/apps/PCPanel.AppImage")));
    }

    @Test
    void leavesTheEntryOfAPackageAlone() throws IOException {
        Files.createDirectories(system.resolve("applications"));
        Files.writeString(system.resolve(FILE), "[Desktop Entry]\n");
        LinuxAppEntry.ensure(user, List.of(system), "/usr/bin/pcpanel");
        assertFalse(Files.exists(user.resolve(FILE)));
    }

    @Test
    void leavesAnEntryOfTheUserAlone() throws IOException {
        Files.createDirectories(user.resolve("applications"));
        Files.writeString(user.resolve(FILE), "[Desktop Entry]\nExec=mine\n");
        assertEquals(List.of("[Desktop Entry]", "Exec=mine"), ensure("/home/me/PCPanel.AppImage"));
    }
}
