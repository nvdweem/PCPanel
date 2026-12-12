package com.getpcpanel.sensors.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;

import org.junit.jupiter.api.Test;

import com.getpcpanel.sensors.dto.Sensor;

import dev.niels.hwinfo.HwInfoReading;

class WindowsSystemSensorsTest {
    @Test
    void gpuLoadIsTheBusiestEngineSummedOverProcesses() {
        var engines = new HashMap<String, Double>();
        WindowsGpuLoad.add(engines, "pid_100_luid_0x00000000_0x0000D1A5_phys_0_eng_0_engtype_3D", 30);
        WindowsGpuLoad.add(engines, "pid_200_luid_0x00000000_0x0000D1A5_phys_0_eng_0_engtype_3D", 25);
        WindowsGpuLoad.add(engines, "pid_100_luid_0x00000000_0x0000D1A5_phys_0_eng_3_engtype_VideoDecode", 40);
        assertEquals(55.0, WindowsGpuLoad.busiest(engines));
        assertEquals(-1, WindowsGpuLoad.busiest(new HashMap<>()));
    }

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
