package com.getpcpanel.sensors.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.getpcpanel.sensors.dto.Sensor;

import dev.niels.hwinfo.HwInfoReading;

class WindowsSystemSensorsTest {
    @Test
    void loadIsTheBusyShareOfTheElapsedTime() {
        assertEquals(-1, WindowsSystemSensors.load(-1, -1, 100, 1000));
        assertEquals(25.0, WindowsSystemSensors.load(100, 1000, 400, 1400));
        assertEquals(-1, WindowsSystemSensors.load(100, 1000, 100, 1000));
    }

    @Test
    void hwInfoIdsSurviveARestart() {
        var reading = new HwInfoReading(0xF0000300, 0, "CPU [#0]: AMD Ryzen", 0x1000000, HwInfoReading.Type.TEMPERATURE, "CPU (Tctl/Tdie)", "°C", 71.75);
        assertEquals(new Sensor("hwinfo:f0000300:0:1000000", "CPU (Tctl/Tdie)", "HWiNFO: CPU [#0]: AMD Ryzen", "°C", 71.75), HwInfoSensors.toSensor(reading));
    }
}
