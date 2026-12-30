package com.getpcpanel.util.concurrent;

import java.util.concurrent.Callable;
import java.util.function.LongSupplier;

import lombok.extern.log4j.Log4j2;

/**
 * A value read again and again on a thread of its own, only while something asks for it. {@link #get()} never waits: it
 * gives what was read last. Unasked for {@link #KEEP_MS} the thread rests until the next ask, and what it read is let go.
 */
@Log4j2
public class AskedReader<T> {
    public static final long KEEP_MS = 60_000;

    private final String name;
    private final long everyMs;
    private final T nothing;
    private final Callable<T> read;
    private final LongSupplier clock;
    private final Runnable changed;
    private T value;
    private boolean fresh;
    private boolean started;
    private long askedAt;

    /** @param nothing what it gives before the first read, and after a read that failed */
    public AskedReader(String name, long everyMs, T nothing, Callable<T> read) {
        this(name, everyMs, nothing, read, () -> {
        });
    }

    /** @param changed run on the reading thread after a read that gave something else than the one before */
    public AskedReader(String name, long everyMs, T nothing, Callable<T> read, Runnable changed) {
        this(name, everyMs, nothing, read, System::currentTimeMillis, changed);
    }

    AskedReader(String name, long everyMs, T nothing, Callable<T> read, LongSupplier clock, Runnable changed) {
        this.name = name;
        this.everyMs = everyMs;
        this.nothing = nothing;
        this.read = read;
        this.clock = clock;
        this.changed = changed;
        value = nothing;
    }

    public synchronized T get() {
        askedAt = clock.getAsLong();
        if (!started) {
            started = true;
            start(this::run);
        }
        notifyAll();
        return value;
    }

    /** For a preview: waits at most {@code millis} for the first read since something started asking; whether it waited for one. */
    public synchronized boolean awaitFirst(long millis) {
        if (!started || fresh || !asked()) {
            return false;
        }
        var until = System.nanoTime() + millis * 1_000_000;
        try {
            while (!fresh) {
                var left = (until - System.nanoTime()) / 1_000_000;
                if (left <= 0) {
                    return false;
                }
                wait(left);
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    protected void start(Runnable reading) {
        Thread.ofPlatform().daemon().name(name).start(reading);
    }

    private boolean asked() {
        return clock.getAsLong() - askedAt <= KEEP_MS;
    }

    private void run() {
        try {
            while (true) {
                if (step()) {
                    Thread.sleep(everyMs);
                } else {
                    synchronized (this) {
                        while (!asked()) {
                            wait();
                        }
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void tellChanged() {
        try {
            changed.run();
        } catch (RuntimeException e) {
            log.debug("Telling that {} changed failed", name, e);
        }
    }

    /** Reads once; false, letting go of what was read, when nothing asked lately. */
    boolean step() {
        synchronized (this) {
            if (!asked()) {
                value = nothing;
                fresh = false;
                return false;
            }
        }
        T now;
        try {
            now = read.call();
        } catch (Exception | LinkageError e) {
            log.debug("{} can't be read", name, e);
            now = nothing;
        }
        boolean differs;
        synchronized (this) {
            var before = value;
            value = now == null ? nothing : now;
            differs = !value.equals(before);
            fresh = true;
            notifyAll();
        }
        if (differs) {
            tellChanged();
        }
        return true;
    }
}
