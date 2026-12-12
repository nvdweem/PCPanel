package com.getpcpanel.sensors.platform.windows;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import lombok.extern.log4j.Log4j2;

/**
 * The GPU load Task Manager shows, from the vendor-neutral {@code GPU Engine} performance counters: each engine's
 * utilisation summed over the processes using it, and the busiest engine of any GPU. A rate counter, so the first
 * {@link #read()} has nothing to report.
 */
@Log4j2
final class WindowsGpuLoad {
    static final String COUNTER = "\\GPU Engine(*)\\Utilization Percentage";

    @Nullable private Pointer query;
    @Nullable private Pointer counter;
    private boolean failed;

    /** The load, 0–100, or -1 when there is none (yet). */
    double read() {
        if (failed || !open()) {
            return -1;
        }
        var pdh = WinPdh.INSTANCE;
        if (pdh.PdhCollectQueryData(query) != WinPdh.ERROR_SUCCESS) {
            return -1;
        }
        var size = new IntByReference();
        var count = new IntByReference();
        var format = WinPdh.PDH_FMT_DOUBLE | WinPdh.PDH_FMT_NOCAP100;
        if (pdh.PdhGetFormattedCounterArrayW(counter, format, size, count, null) != WinPdh.PDH_MORE_DATA || size.getValue() <= 0) {
            return -1;
        }
        var buffer = new Memory(size.getValue());
        if (pdh.PdhGetFormattedCounterArrayW(counter, format, size, count, buffer) != WinPdh.ERROR_SUCCESS) {
            return -1;
        }
        var perEngine = new HashMap<String, Double>();
        for (var i = 0; i < count.getValue(); i++) {
            var at = (long) i * WinPdh.ITEM_SIZE;
            var status = buffer.getInt(at + WinPdh.ITEM_STATUS_OFFSET);
            var name = buffer.getPointer(at);
            if (status > 1 || name == null) {
                continue; // Neither PDH_CSTATUS_VALID_DATA nor PDH_CSTATUS_NEW_DATA.
            }
            add(perEngine, name.getWideString(0), buffer.getDouble(at + WinPdh.ITEM_VALUE_OFFSET));
        }
        return busiest(perEngine);
    }

    /** Adds one process's share of an engine; the instance is {@code pid_<pid>_luid_<gpu>_phys_<n>_eng_<n>_engtype_<type>}. */
    static void add(Map<String, Double> perEngine, String instance, double value) {
        var luid = instance.indexOf("luid_");
        perEngine.merge(luid < 0 ? instance : instance.substring(luid), value, Double::sum);
    }

    static double busiest(Map<String, Double> perEngine) {
        var max = perEngine.values().stream().mapToDouble(Double::doubleValue).max();
        return max.isPresent() ? Math.max(0, Math.min(100, max.getAsDouble())) : -1;
    }

    private boolean open() {
        if (query != null) {
            return true;
        }
        try {
            var pdh = WinPdh.INSTANCE;
            var q = new PointerByReference();
            if (pdh.PdhOpenQueryW(null, null, q) != WinPdh.ERROR_SUCCESS) {
                failed = true;
                return false;
            }
            var c = new PointerByReference();
            if (pdh.PdhAddEnglishCounterW(q.getValue(), new WString(COUNTER), null, c) != WinPdh.ERROR_SUCCESS) {
                pdh.PdhCloseQuery(q.getValue());
                failed = true;
                return false;
            }
            query = q.getValue();
            counter = c.getValue();
            return true;
        } catch (Throwable t) {
            log.debug("GPU performance counters unavailable", t);
            failed = true;
            return false;
        }
    }
}
