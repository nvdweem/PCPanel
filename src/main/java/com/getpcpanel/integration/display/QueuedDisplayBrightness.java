package com.getpcpanel.integration.display;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import javax.annotation.Nullable;

import com.getpcpanel.integration.display.DisplayPower.DisplayInfo;

import lombok.extern.log4j.Log4j2;

/**
 * Keeps a dial ahead of slow monitors: a write over DDC/CI takes a tenth of a second or more, so writes run on a thread
 * of their own, which always takes the newest level and skips the ones in between. The levels read are kept, and read
 * again in the background when they are asked for and older than {@link #refreshAfter()}.
 */
@Log4j2
public abstract class QueuedDisplayBrightness implements DisplayBrightness {
    /** A monitor can still report the level from before a write for a moment. */
    private static final long SETTLE_NANOS = Duration.ofSeconds(2).toNanos();

    protected Executor worker = worker();
    protected LongSupplier clock = System::nanoTime;
    /** Levels to write by the monitors they are for, oldest first; guarded by itself. */
    private final Map<List<String>, Float> pending = new LinkedHashMap<>();
    private final AtomicBoolean writing = new AtomicBoolean();
    private final AtomicBoolean reading = new AtomicBoolean();
    /** The level per monitor, in the platform's order. */
    private volatile Map<String, Float> levels = Map.of();
    @Nullable private volatile Long readAt;
    @Nullable private volatile Long wroteAt;

    /** The brightness, 0..1, of every monitor that has one, in the platform's order. */
    protected abstract Map<DisplayInfo, Float> read() throws Exception;

    /** Writes the brightness of one monitor, which {@link #read()} gave; false when it did not take it. */
    protected abstract boolean write(String id, float level) throws Exception;

    protected abstract Duration refreshAfter();

    @Override
    public List<DisplayInfo> list() {
        return List.copyOf(refresh().keySet());
    }

    @Override
    public void set(List<String> ids, float level) {
        synchronized (pending) {
            var key = List.copyOf(ids);
            pending.remove(key); // the newest level goes last, so it also wins over an older one for all monitors
            pending.put(key, Math.clamp(level, 0f, 1f));
        }
        if (writing.compareAndSet(false, true)) {
            worker.execute(this::writePending);
        }
    }

    @Override
    @Nullable
    public Float level(List<String> ids) {
        if (due() && reading.compareAndSet(false, true)) {
            worker.execute(() -> {
                try {
                    refresh();
                } finally {
                    reading.set(false);
                }
            });
        }
        var known = levels;
        return (ids.isEmpty() ? known.keySet() : ids).stream().map(known::get).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private boolean due() {
        var now = clock.getAsLong();
        var read = readAt;
        var wrote = wroteAt;
        return (read == null || now - read > refreshAfter().toNanos()) && (wrote == null || now - wrote > SETTLE_NANOS);
    }

    private void writePending() {
        // Cleared first: a level set from here on starts another round.
        writing.set(false);
        Map<List<String>, Float> todo;
        synchronized (pending) {
            todo = new LinkedHashMap<>(pending);
            pending.clear();
        }
        if (todo.isEmpty()) {
            return;
        }
        if (levels.isEmpty() || !levels.keySet().containsAll(todo.keySet().stream().flatMap(List::stream).toList())) {
            if (readAt == null || due()) {
                refresh();
            }
        }
        var perMonitor = new LinkedHashMap<String, Float>();
        todo.forEach((ids, level) -> (ids.isEmpty() ? levels.keySet() : ids).stream().filter(levels::containsKey).forEach(id -> perMonitor.put(id, level)));
        var updated = new LinkedHashMap<>(levels);
        perMonitor.forEach((id, level) -> {
            if (tryWrite(id, level)) {
                updated.put(id, level);
            }
        });
        levels = updated;
        wroteAt = clock.getAsLong();
    }

    private boolean tryWrite(String id, float level) {
        try {
            if (write(id, level)) {
                return true;
            }
            log.debug("Monitor {} did not take a new brightness", id);
        } catch (Throwable e) { // NOSONAR - a missing native class is an Error, and the queue must go on
            log.warn("Unable to set the brightness of monitor {}: {}", id, e.toString());
        }
        return false;
    }

    private synchronized Map<DisplayInfo, Float> refresh() {
        Map<DisplayInfo, Float> found = Map.of();
        try {
            found = read();
        } catch (Throwable e) { // NOSONAR - as in tryWrite
            log.warn("Unable to read the brightness of the monitors: {}", e.toString());
        }
        var byId = new LinkedHashMap<String, Float>();
        found.forEach((display, level) -> byId.put(display.id(), level));
        levels = byId;
        readAt = clock.getAsLong();
        return found;
    }

    private static Executor worker() {
        var executor = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                r -> Thread.ofPlatform().daemon().name("display-brightness").unstarted(r));
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /** Ids made unique: a second monitor with the same id gets " (2)". */
    public static List<String> unique(List<String> ids) {
        var result = new ArrayList<String>();
        for (var id : ids) {
            var candidate = id;
            for (var n = 2; result.contains(candidate); n++) {
                candidate = id + " (" + n + ")";
            }
            result.add(candidate);
        }
        return result;
    }
}
