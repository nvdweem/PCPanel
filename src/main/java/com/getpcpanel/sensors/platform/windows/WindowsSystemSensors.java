package com.getpcpanel.sensors.platform.windows;

import java.util.ArrayList;
import java.util.List;

import com.getpcpanel.platform.WindowsBuild;
import com.getpcpanel.sensors.SensorSource;
import com.getpcpanel.sensors.dto.Sensor;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;

import jakarta.enterprise.context.ApplicationScoped;

/** CPU load, memory use and GPU load, from the Win32 API and performance counters (no driver, no admin rights). */
@WindowsBuild
@ApplicationScoped
public class WindowsSystemSensors implements SensorSource {
    static final String GROUP = "System";

    private final WindowsGpuLoad gpu = new WindowsGpuLoad();
    private long lastIdle = -1;
    private long lastTotal = -1;

    @Override
    public List<Sensor> read() {
        var result = new ArrayList<Sensor>(3);
        var cpu = cpuLoad();
        if (cpu >= 0) {
            result.add(new Sensor("cpu", "CPU load", GROUP, "%", cpu));
        }
        var memory = new WinBase.MEMORYSTATUSEX();
        if (Kernel32.INSTANCE.GlobalMemoryStatusEx(memory)) {
            var total = memory.ullTotalPhys.longValue();
            if (total > 0) {
                result.add(new Sensor("memory", "Memory used", GROUP, "%", 100.0 * (total - memory.ullAvailPhys.longValue()) / total));
            }
        }
        var gpuLoad = gpu.read();
        if (gpuLoad >= 0) {
            result.add(new Sensor("gpu", "GPU load", GROUP, "%", gpuLoad));
        }
        return result;
    }

    /** The share of time not idle since the previous call, 0–100; -1 on the first call. */
    private double cpuLoad() {
        var idle = new WinBase.FILETIME();
        var kernel = new WinBase.FILETIME();
        var user = new WinBase.FILETIME();
        if (!Kernel32.INSTANCE.GetSystemTimes(idle, kernel, user)) {
            return -1;
        }
        // Kernel time includes idle time.
        var idleNow = ticks(idle);
        var totalNow = ticks(kernel) + ticks(user);
        var load = load(lastIdle, lastTotal, idleNow, totalNow);
        lastIdle = idleNow;
        lastTotal = totalNow;
        return load;
    }

    /** Busy time over total time between two samples, 0–100; -1 without a previous sample or elapsed time. */
    static double load(long idleBefore, long totalBefore, long idleNow, long totalNow) {
        var total = totalNow - totalBefore;
        if (idleBefore < 0 || total <= 0) {
            return -1;
        }
        return Math.max(0, Math.min(100, 100.0 * (total - (idleNow - idleBefore)) / total));
    }

    private static long ticks(WinBase.FILETIME t) {
        return ((long) t.dwHighDateTime << 32) | (t.dwLowDateTime & 0xFFFFFFFFL);
    }
}
