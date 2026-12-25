package com.getpcpanel.device.provider.pcpanel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.rest.model.dto.PanelAccessDto;

class LinuxPanelAccessTest {
    @TempDir Path temp;
    private Path sys;

    @BeforeEach
    void setUp() throws IOException {
        sys = Files.createTempDirectory(temp, "hidraw");
        device("hidraw0", "0003:0000046D:0000C548");
    }

    private void device(String node, String hidId) throws IOException {
        var device = Files.createDirectories(sys.resolve(node).resolve("device"));
        Files.writeString(device.resolve("uevent"), "DRIVER=hid-generic\nHID_ID=" + hidId + "\nHID_NAME=x\n");
    }

    @Test
    void otherDevicesAreNotAPanel() {
        assertEquals(new PanelAccessDto(false, false), LinuxPanelAccess.read(sys, node -> false));
    }

    @Test
    void aPanelThisUserCannotOpenIsBlocked() throws IOException {
        device("hidraw7", "0003:00000483:0000A3C5");
        assertEquals(new PanelAccessDto(true, true), LinuxPanelAccess.read(sys, "hidraw0"::equals));
        assertEquals(new PanelAccessDto(true, false), LinuxPanelAccess.read(sys, "hidraw7"::equals));
    }

    @Test
    void everyModelIsRecognized() throws IOException {
        for (var id : new String[] { "0003:000004D8:0000EB52", "0003:00000483:0000A3C4", "0003:00000483:0000A3C5" }) {
            device("hidraw7", id);
            assertEquals(new PanelAccessDto(true, true), LinuxPanelAccess.read(sys, node -> false), id);
        }
    }

    @Test
    void oneBlockedPanelOfTwoIsReported() throws IOException {
        device("hidraw7", "0003:00000483:0000A3C5");
        device("hidraw8", "0003:00000483:0000A3C4");
        assertEquals(new PanelAccessDto(true, true), LinuxPanelAccess.read(sys, "hidraw7"::equals));
    }

    @Test
    void aSystemWithoutHidrawHasNoPanel() {
        assertEquals(new PanelAccessDto(false, false), LinuxPanelAccess.read(sys.resolve("missing"), node -> true));
    }
}
