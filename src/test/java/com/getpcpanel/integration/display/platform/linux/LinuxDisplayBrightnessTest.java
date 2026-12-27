package com.getpcpanel.integration.display.platform.linux;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.display.DisplayPower.DisplayInfo;
import com.getpcpanel.util.os.CannedProcessHelper;

class LinuxDisplayBrightnessTest {
    private static final Map<String, String> ANSWERS = Map.of(
            "ddcutil detect --brief", """
                    Display 1
                       I2C bus:  /dev/i2c-3
                       Monitor:  DEL:DELL S3221QS:123
                    Display 2
                       I2C bus:  /dev/i2c-5
                       Monitor:  SAM:U28E590:456
                    """,
            "ddcutil getvcp 10 --brief --bus 3", "VCP 10 C 60 80\n",
            "ddcutil getvcp 10 --brief --bus 5", "VCP 10 ERR\n",
            "ddcutil setvcp 10 40 --bus 3", "");

    @Test
    void withoutPlasmaItGoesOverDdc() throws Exception {
        var issued = new ArrayList<String>();
        var sut = new LinuxDisplayBrightness() {
            @Override
            protected DBusConnection plasma() {
                return null;
            }
        };
        sut.processes = new CannedProcessHelper() {
            @Override
            protected String answer(String line) {
                issued.add(line);
                return ANSWERS.get(line);
            }
        };

        assertEquals(Map.of(new DisplayInfo("3", "DELL S3221QS · Display 1"), 0.75f), sut.read());
        assertEquals(true, sut.write("3", 0.5f));
        assertEquals("ddcutil setvcp 10 40 --bus 3", issued.getLast());
        assertEquals(false, sut.write("5", 0.5f));
    }

    @Test
    void readsTheBriefAnswer() {
        assertArrayEquals(new int[] { 75, 100 }, LinuxDisplayBrightness.parseValue(List.of("VCP 10 C 75 100")));
        assertNull(LinuxDisplayBrightness.parseValue(List.of("VCP 10 C 0 0")));
        assertNull(LinuxDisplayBrightness.parseValue(List.of("VCP 10 ERR")));
    }
}
