package com.getpcpanel.sensors.platform.linux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.sensors.SensorSource;
import com.getpcpanel.sensors.dto.Sensor;

import jakarta.enterprise.context.ApplicationScoped;
import one.util.streamex.StreamEx;

/**
 * CPU load and memory use from {@code /proc}, an AMD GPU's load from its DRM device, and every temperature and fan
 * the kernel's hwmon drivers expose under {@code /sys/class/hwmon} — all plain files, readable without root.
 */
@LinuxBuild
@ApplicationScoped
public class LinuxSystemSensors implements SensorSource {
    static final String GROUP = "System";
    private static final Pattern INPUT = Pattern.compile("(temp|fan)(\\d+)_input");

    private final Path root;
    private long lastIdle = -1;
    private long lastTotal = -1;

    public LinuxSystemSensors() {
        this(Path.of("/"));
    }

    LinuxSystemSensors(Path root) {
        this.root = root;
    }

    @Override
    public List<Sensor> read() {
        var result = new ArrayList<Sensor>();
        var cpu = cpuLoad();
        if (cpu >= 0) {
            result.add(new Sensor("cpu", "CPU load", GROUP, "%", cpu));
        }
        var memory = memoryUsed();
        if (memory >= 0) {
            result.add(new Sensor("memory", "Memory used", GROUP, "%", memory));
        }
        var gpu = gpuLoad();
        if (gpu >= 0) {
            result.add(new Sensor("gpu", "GPU load", GROUP, "%", gpu));
        }
        result.addAll(hwmon());
        return result;
    }

    /** From the {@code cpu} line of {@code /proc/stat}: the share of time not idle since the previous call. */
    private double cpuLoad() {
        var line = StreamEx.of(lines(root.resolve("proc/stat"))).findFirst(l -> l.startsWith("cpu ")).orElse(null);
        if (line == null) {
            return -1;
        }
        var fields = line.trim().split("\\s+");
        if (fields.length < 5) {
            return -1;
        }
        long total = 0;
        // user nice system idle iowait irq softirq steal; guest time is already counted in user.
        for (var i = 1; i < Math.min(fields.length, 9); i++) {
            total += Long.parseLong(fields[i]);
        }
        var idle = Long.parseLong(fields[4]) + (fields.length > 5 ? Long.parseLong(fields[5]) : 0);
        var elapsed = total - lastTotal;
        var load = lastTotal < 0 || elapsed <= 0 ? -1 : Math.max(0, Math.min(100, 100.0 * (elapsed - (idle - lastIdle)) / elapsed));
        lastIdle = idle;
        lastTotal = total;
        return load;
    }

    /** {@code MemTotal} less {@code MemAvailable}, as a percentage of {@code MemTotal}. */
    private double memoryUsed() {
        var values = new HashMap<String, Long>();
        for (var line : lines(root.resolve("proc/meminfo"))) {
            var parts = line.split(":\\s*");
            if (parts.length == 2) {
                var number = parts[1].split("\\s+")[0];
                try {
                    values.put(parts[0], Long.parseLong(number));
                } catch (NumberFormatException ignored) {
                    // Not a number: not a line this needs.
                }
            }
        }
        var total = values.get("MemTotal");
        var available = values.get("MemAvailable");
        return total == null || available == null || total <= 0 ? -1 : 100.0 * (total - available) / total;
    }

    /** The first AMD GPU's {@code gpu_busy_percent}. */
    private double gpuLoad() {
        return StreamEx.of(list(root.resolve("sys/class/drm")))
                       .filter(p -> p.getFileName().toString().matches("card\\d+"))
                       .sorted()
                       .map(p -> number(p.resolve("device/gpu_busy_percent")))
                       .nonNull()
                       .findFirst()
                       .orElse(-1.0);
    }

    /** Every {@code tempN_input} (millidegrees) and {@code fanN_input} (RPM), named by its label when the driver gives one. */
    private List<Sensor> hwmon() {
        var result = new ArrayList<Sensor>();
        Map<String, Integer> seen = new HashMap<>();
        for (var chip : StreamEx.of(list(root.resolve("sys/class/hwmon"))).sorted(this::byIndex).toList()) {
            var name = StreamEx.of(lines(chip.resolve("name"))).findFirst().map(String::trim).orElse(chip.getFileName().toString());
            // Two chips of one driver (two NVMe drives) share a name; the second is "nvme#2".
            var nth = seen.merge(name, 1, Integer::sum);
            var chipId = nth == 1 ? name : name + '#' + nth;
            for (var input : StreamEx.of(list(chip)).sorted().toList()) {
                var m = INPUT.matcher(input.getFileName().toString());
                if (!m.matches()) {
                    continue;
                }
                var value = number(input);
                if (value == null) {
                    continue;
                }
                var kind = m.group(1);
                var label = StreamEx.of(lines(chip.resolve(kind + m.group(2) + "_label"))).findFirst().map(String::trim)
                                    .orElse(kind + m.group(2));
                var temperature = "temp".equals(kind);
                result.add(new Sensor("hwmon:" + chipId + '/' + kind + m.group(2), label, chipId, temperature ? "°C" : "RPM",
                        temperature ? value / 1000 : value));
            }
        }
        return result;
    }

    private int byIndex(Path a, Path b) {
        return Integer.compare(index(a), index(b));
    }

    private static int index(Path p) {
        var digits = p.getFileName().toString().replaceAll("\\D", "");
        return digits.isEmpty() ? 0 : Integer.parseInt(digits);
    }

    private static List<String> lines(Path file) {
        try {
            return Files.readAllLines(file);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    @Nullable
    private static Double number(Path file) {
        try {
            return Double.parseDouble(Files.readString(file).trim());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static List<Path> list(Path dir) {
        try (var entries = Files.list(dir)) {
            return entries.toList();
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }
}
