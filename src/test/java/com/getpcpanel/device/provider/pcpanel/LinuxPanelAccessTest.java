package com.getpcpanel.device.provider.pcpanel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.rest.model.dto.PanelAccessDto;
import com.getpcpanel.rest.model.dto.PanelAllowDto.Outcome;
import com.getpcpanel.util.os.FakeProcess;
import com.getpcpanel.util.os.ProcessHelper;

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

    /** An access whose password dialog is answered by {@code answer}, a {@link FakeProcess} mode. */
    private static LinuxPanelAccess answering(AtomicReference<List<String>> asked, String... answer) {
        var access = new LinuxPanelAccess();
        access.processes = new ProcessHelper() {
            @Override
            protected ProcessBuilder builder(String... command) {
                asked.set(List.of(command));
                return super.builder(FakeProcess.command(answer));
            }
        };
        return access;
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void allowingRunsTheScriptAsRootWithTheRule() {
        var asked = new AtomicReference<List<String>>();
        assertEquals(Outcome.allowed, answering(asked, "cat").allow());
        var command = asked.get();
        assertEquals(List.of("pkexec", "/bin/sh", "-c", LinuxPanelAccess.SCRIPT, "pcpanel-access", LinuxPanelAccess.RULE),
                command.subList(command.indexOf("pkexec"), command.size()));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void aClosedDialogIsNotAFailure() {
        var asked = new AtomicReference<List<String>>();
        assertEquals(Outcome.canceled, answering(asked, "fail", "126", "Request dismissed").allow());
        var access = answering(asked, "fail", "127", "Not authorized");
        assertEquals(Outcome.failed, access.allow());
        assertEquals(Outcome.failed, access.allow(), "asking again is possible");
    }

    @Test
    void theRuleNamesEveryPackagedDevice() throws IOException {
        var packaged = Pattern.compile("^KERNEL.*idVendor}==\"(\\w+)\".*idProduct}==\"(\\w+)\"", Pattern.MULTILINE)
                .matcher(Files.readString(Path.of("packaging/linux/70-pcpanel.rules"))).results().toList();
        assertEquals(DeviceType.ALL.size(), packaged.size());
        for (var device : packaged) {
            assertTrue(LinuxPanelAccess.RULE.contains(device.group(1)) && LinuxPanelAccess.RULE.contains(device.group(2)), device.group());
        }
    }
}
