package com.getpcpanel.sleepdetection;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import javax.annotation.Nullable;

import com.sun.jna.ptr.IntByReference;

import lombok.extern.log4j.Log4j2;

/**
 * Tells a wake the user sees from a macOS maintenance ("dark") wake by whether a display is on. With Power Nap the Mac
 * wakes in the background every 15 minutes or so through the night, with the displays off, and IOKit reports some of
 * those wakes as wakes but never the sleep that follows them. So a wake with every display off becomes
 * {@link SystemEventType#wokeWithDisplaysOff}, and the displays are checked every {@link #CHECK_INTERVAL} until one
 * comes on, which is reported as {@link SystemEventType#displayOn}. That also covers the wake that follows sleeps
 * nobody reported. The checks only run while the panels wait for a display; while the Mac sleeps they do not run at
 * all.
 */
@Log4j2
final class MacWakeDisplays implements AutoCloseable {
    static final Duration CHECK_INTERVAL = Duration.ofSeconds(2);
    private static final int MAX_DISPLAYS = 32;

    private final Consumer<SystemEventType> sink;
    private final BooleanSupplier displaysAsleep;
    private final ScheduledExecutorService scheduler;
    private @Nullable ScheduledFuture<?> watch;

    MacWakeDisplays(Consumer<SystemEventType> sink) {
        this(sink, MacWakeDisplays::allDisplaysAsleep, Executors.newSingleThreadScheduledExecutor(r -> {
            var t = new Thread(r, "mac-display-watch");
            t.setDaemon(true);
            return t;
        }));
    }

    MacWakeDisplays(Consumer<SystemEventType> sink, BooleanSupplier displaysAsleep, ScheduledExecutorService scheduler) {
        this.sink = sink;
        this.displaysAsleep = displaysAsleep;
        this.scheduler = scheduler;
    }

    /** Hands {@code type} on, a wake with every display off as {@link SystemEventType#wokeWithDisplaysOff}. */
    synchronized void deliver(SystemEventType type) {
        if (type != SystemEventType.resumedFromSuspend || !asleep()) {
            sink.accept(type);
            return;
        }
        sink.accept(SystemEventType.wokeWithDisplaysOff);
        if (watch == null && !scheduler.isShutdown()) {
            watch = scheduler.scheduleWithFixedDelay(this::check, CHECK_INTERVAL.toMillis(), CHECK_INTERVAL.toMillis(),
                    TimeUnit.MILLISECONDS);
        }
    }

    private synchronized void check() {
        if (watch == null || asleep()) {
            return;
        }
        watch.cancel(false);
        watch = null;
        sink.accept(SystemEventType.displayOn);
    }

    private boolean asleep() {
        try {
            return displaysAsleep.getAsBoolean();
        } catch (Throwable e) {
            log.debug("Unable to read whether the displays are asleep", e);
            return false; // as without this check: the wake relights
        }
    }

    /** Whether every online display is asleep; false without any, so a Mac without a display relights on wake. */
    static boolean allDisplaysAsleep() {
        var cg = MacPowerLib.CoreGraphics.INSTANCE;
        var ids = new int[MAX_DISPLAYS];
        var count = new IntByReference();
        if (cg.CGGetOnlineDisplayList(MAX_DISPLAYS, ids, count) != 0 || count.getValue() == 0) {
            return false;
        }
        for (var i = 0; i < count.getValue(); i++) {
            if (!cg.CGDisplayIsAsleep(ids[i])) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
