package com.getpcpanel.util.concurrent;

import javax.annotation.Nullable;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;

import lombok.extern.log4j.Log4j2;

/**
 * Pauses a thread for a few milliseconds. Windows rounds an ordinary sleep up to its 15.6 ms clock tick, so there it waits
 * on a high-resolution timer. One instance per thread.
 */
@Log4j2
public final class ShortPause implements AutoCloseable {
    private static final int CREATE_WAITABLE_TIMER_HIGH_RESOLUTION = 0x2;
    private static final int TIMER_ALL_ACCESS = 0x1F0003;
    private static final long UNITS_PER_MILLI = 10_000; // of 100 ns
    @Nullable private Pointer timer;

    public ShortPause() {
        if (Platform.isWindows()) {
            timer = kernel32("CreateWaitableTimerExW").invokePointer(new Object[] { null, null, CREATE_WAITABLE_TIMER_HIGH_RESOLUTION, TIMER_ALL_ACCESS });
            if (timer == null) {
                log.debug("No high-resolution timer; pausing by the system clock");
            }
        }
    }

    public void millis(int millis) {
        if (timer != null) {
            try (var due = new Memory(Long.BYTES)) {
                due.setLong(0, -millis * UNITS_PER_MILLI); // negative: from now
                if (kernel32("SetWaitableTimer").invokeInt(new Object[] { timer, due, 0, null, null, 0 }) != 0
                        && kernel32("WaitForSingleObject").invokeInt(new Object[] { timer, 1000 }) == 0) {
                    return;
                }
            }
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        if (timer != null) {
            kernel32("CloseHandle").invokeInt(new Object[] { timer });
            timer = null;
        }
    }

    private static Function kernel32(String name) {
        return Function.getFunction("kernel32", name);
    }
}
