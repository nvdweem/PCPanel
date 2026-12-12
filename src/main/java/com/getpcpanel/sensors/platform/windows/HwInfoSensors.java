package com.getpcpanel.sensors.platform.windows;

import java.util.List;

import com.getpcpanel.platform.WindowsBuild;
import com.getpcpanel.sensors.SensorSource;
import com.getpcpanel.sensors.dto.Sensor;

import dev.niels.hwinfo.HwInfoReading;
import dev.niels.hwinfo.HwInfoSharedMemory;
import jakarta.enterprise.context.ApplicationScoped;

/** Every reading HWiNFO shares (its "Shared Memory Support" option): temperatures, fans, voltages, loads, … */
@WindowsBuild
@ApplicationScoped
public class HwInfoSensors implements SensorSource {
    static final String PREFIX = "hwinfo:";

    private final HwInfoSharedMemory memory = new HwInfoSharedMemory();

    @Override
    public List<Sensor> read() {
        return memory.read().stream()
                     .filter(r -> r.type() != HwInfoReading.Type.NONE)
                     .map(HwInfoSensors::toSensor)
                     .toList();
    }

    static Sensor toSensor(HwInfoReading r) {
        var id = PREFIX + Integer.toHexString(r.sensorId()) + ':' + r.sensorInstance() + ':' + Integer.toHexString(r.readingId());
        return new Sensor(id, r.label(), "HWiNFO: " + r.sensorName(), r.unit(), r.value());
    }
}
