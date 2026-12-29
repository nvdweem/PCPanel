package com.getpcpanel.util.concurrent;

import javax.annotation.Nullable;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;

import lombok.extern.log4j.Log4j2;

/**
 * Pauses a thread for a few milliseconds. Windows rounds an ordinary sleep up to its 15.6 ms clock tick, so there it waits
 * on a high-resolution timer. macOS wakes an ordinary thread milliseconds late to save power, but not a real-time one, which
 * the thread that creates this becomes. One instance per thread, on a thread that does nothing else.
 */
@Log4j2
public final class ShortPause implements AutoCloseable {
    private static final int CREATE_WAITABLE_TIMER_HIGH_RESOLUTION = 0x2;
    private static final int TIMER_ALL_ACCESS = 0x1F0003;
    private static final long UNITS_PER_MILLI = 10_000; // of 100 ns
    private static final int THREAD_TIME_CONSTRAINT_POLICY = 2;
    @Nullable private Pointer timer;

    public ShortPause() {
        if (Platform.isWindows()) {
            timer = kernel32("CreateWaitableTimerExW").invokePointer(new Object[] { null, null, CREATE_WAITABLE_TIMER_HIGH_RESOLUTION, TIMER_ALL_ACCESS });
            if (timer == null) {
                log.debug("No high-resolution timer; pausing by the system clock");
            }
        } else if (Platform.isMac()) {
            wakeOnTime();
        }
    }

    /** Makes this a real-time thread: it works for 0.1 ms of every millisecond, done within half of it. */
    private static void wakeOnTime() {
        try (var timebase = new Memory(2 * Integer.BYTES); var policy = new Memory(4 * Integer.BYTES)) {
            system("mach_timebase_info").invokeInt(new Object[] { timebase });
            var milli = (int) (1_000_000L * timebase.getInt(Integer.BYTES) / timebase.getInt(0)); // in the system's clock ticks
            policy.setInt(0, milli); // period
            policy.setInt(Integer.BYTES, milli / 10); // computation
            policy.setInt(2 * Integer.BYTES, milli / 2); // constraint
            policy.setInt(3 * Integer.BYTES, 1); // preemptible
            var thread = system("pthread_mach_thread_np").invokeInt(new Object[] { system("pthread_self").invokePointer(new Object[0]) });
            var status = system("thread_policy_set").invokeInt(new Object[] { thread, THREAD_TIME_CONSTRAINT_POLICY, policy, 4 });
            if (status != 0) {
                log.debug("No real-time thread (status {}); pauses can take longer", status);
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

    private static Function system(String name) {
        return Function.getFunction("System", name);
    }

    private static Function kernel32(String name) {
        return Function.getFunction("kernel32", name);
    }
}
