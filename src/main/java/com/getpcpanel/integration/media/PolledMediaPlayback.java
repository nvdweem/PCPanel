package com.getpcpanel.integration.media;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.util.concurrent.AskedReader;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * A {@link MediaPlayback} that reads its players every {@link #POLL_MILLIS} on a daemon thread of its own, started by
 * the first {@link #sessions()}. {@link #read()} runs on that thread only.
 */
@Log4j2
public abstract class PolledMediaPlayback implements MediaPlayback {
    static final long POLL_MILLIS = 1_000;
    static final long MAX_PAUSE_MILLIS = 60_000;
    private final AtomicBoolean started = new AtomicBoolean();
    private static final long FIRST_READ_MILLIS = 3_000;
    private final CountDownLatch firstRead = new CountDownLatch(1);
    private static final long SONGS_MILLIS = 1_500;
    private volatile List<Session> sessions = List.of();
    private final Object songsLock = new Object();
    private volatile long songsWantedAt = Long.MIN_VALUE;
    /** Whether {@link #sessions} was read with what the players play. */
    private boolean songsRead;
    @Inject @Nullable protected Event<StateChangedEvent> changed;

    /**
     * Reads the players; throws or returns null when they can't be read now, after which it is called again later, so an
     * implementation lets go of a connection that failed.
     */
    @Nullable
    protected abstract List<Session> read() throws Exception;

    /** Whether what the players play is asked for, so {@link #read()} is to tell it. */
    protected boolean songsWanted() {
        return songsWantedAt != Long.MIN_VALUE && System.currentTimeMillis() - songsWantedAt <= AskedReader.KEEP_MS;
    }

    @Override
    public void wantSongs() {
        songsWantedAt = System.currentTimeMillis();
    }

    @Override
    public boolean awaitSongs() {
        if (!songsWanted()) {
            return false;
        }
        sessions();
        var until = System.nanoTime() + SONGS_MILLIS * 1_000_000;
        synchronized (songsLock) {
            var waited = false;
            while (!songsRead) {
                var left = (until - System.nanoTime()) / 1_000_000;
                if (left <= 0) {
                    return waited;
                }
                waited = true;
                try {
                    songsLock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return waited;
        }
    }

    @Override
    public List<Session> sessions() {
        if (started.compareAndSet(false, true)) {
            Thread.ofPlatform().daemon().name("media-playback").start(this::poll);
        }
        return sessions;
    }

    @Override
    public void awaitFirstRead() {
        sessions();
        try {
            if (!firstRead.await(FIRST_READ_MILLIS, TimeUnit.MILLISECONDS)) {
                log.debug("The media players have not answered yet");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void poll() {
        var failures = 0;
        while (true) {
            try {
                var withSongs = songsWanted();
                var read = read();
                if (read == null) {
                    throw new IllegalStateException("the players are not available");
                }
                show(read);
                synchronized (songsLock) {
                    songsRead = withSongs;
                    songsLock.notifyAll();
                }
                failures = 0;
            } catch (LinkageError e) { // the system has no such library: trying again changes nothing
                log.info("Media playback status can't be read: {}", e.toString());
                show(List.of());
                firstRead.countDown();
                return;
            } catch (Exception e) { // NOSONAR - reading players is optional, it must never take the app down
                if (failures++ == 0) {
                    log.info("Media playback status can't be read, trying again: {}", e.toString());
                }
                log.debug("Media playback read failed", e);
                show(List.of());
            }
            firstRead.countDown();
            try {
                Thread.sleep(pauseMillis(failures));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void show(List<Session> now) {
        var before = sessions;
        sessions = now;
        if (!now.equals(before)) {
            fireChanged();
        }
    }

    void fireChanged() {
        if (changed != null) {
            changed.fire(new StateChangedEvent(Source.media));
        }
    }

    /** The wait before the next read: longer after each failure in a row, up to {@link #MAX_PAUSE_MILLIS}. */
    long pauseMillis(int failures) {
        return Math.min(POLL_MILLIS << Math.min(failures, 10), MAX_PAUSE_MILLIS);
    }
}
