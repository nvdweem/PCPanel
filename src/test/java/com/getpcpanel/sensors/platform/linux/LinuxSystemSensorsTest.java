package com.getpcpanel.sensors.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.sensors.dto.Sensor;

class LinuxSystemSensorsTest {
    @Test
    void readsProcAndHwmon(@TempDir Path root) throws IOException {
        write(root, "proc/stat", "cpu  100 0 100 700 100 0 0 0 0 0\ncpu0 1 2 3 4\n");
        write(root, "proc/meminfo", "MemTotal:       16000000 kB\nMemFree:  1000 kB\nMemAvailable:    4000000 kB\n");
        write(root, "sys/class/drm/card0/device/gpu_busy_percent", "42\n");
        write(root, "sys/class/hwmon/hwmon0/name", "k10temp\n");
        write(root, "sys/class/hwmon/hwmon0/temp1_input", "45250\n");
        write(root, "sys/class/hwmon/hwmon0/temp1_label", "Tctl\n");
        write(root, "sys/class/hwmon/hwmon1/name", "nvme\n");
        write(root, "sys/class/hwmon/hwmon1/temp1_input", "38000\n");
        write(root, "sys/class/hwmon/hwmon2/name", "nvme\n");
        write(root, "sys/class/hwmon/hwmon2/fan1_input", "1200\n");

        var sensors = new LinuxSystemSensors(root);
        assertTrue(sensors.read().stream().noneMatch(s -> "cpu".equals(s.id())), "the first read has no earlier sample to compare with");

        write(root, "proc/stat", "cpu  200 0 200 1000 200 0 0 0 0 0\n");
        var byId = sensors.read().stream().collect(Collectors.toMap(Sensor::id, Function.identity()));

        // 600 ticks elapsed, 400 of them idle or waiting.
        assertEquals(100.0 / 3, byId.get("cpu").value(), 1e-9);
        assertEquals(75.0, byId.get("memory").value());
        assertEquals(42.0, byId.get("gpu").value());
        assertEquals(new Sensor("hwmon:k10temp/temp1", "Tctl", "k10temp", "°C", 45.25), byId.get("hwmon:k10temp/temp1"));
        assertEquals(38.0, byId.get("hwmon:nvme/temp1").value());
        assertEquals(new Sensor("hwmon:nvme#2/fan1", "fan1", "nvme#2", "RPM", 1200), byId.get("hwmon:nvme#2/fan1"));
    }

    private static void write(Path root, String file, String content) throws IOException {
        var path = root.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
