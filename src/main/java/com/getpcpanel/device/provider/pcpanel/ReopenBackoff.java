package com.getpcpanel.device.provider.pcpanel;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * When a panel whose connection failed may be opened again. The first time that is at once; a panel that keeps failing
 * soon after it opened waits longer each time, so it does not connect and disconnect every few seconds.
 */
final class ReopenBackoff {
    /** A connection that lasted this long was a good one: the next failure counts as the first. */
    static final long STABLE_MS = 10_000;
    static final long FIRST_WAIT_MS = 6_000;
    static final long MAX_WAIT_MS = 60_000;

    private final LongSupplier clock;
    private final Map<String, State> states = new ConcurrentHashMap<>();

    /** @param clock milliseconds */
    ReopenBackoff(LongSupplier clock) {
        this.clock = clock;
    }

    void connected(String key) {
        states.compute(key, (k, state) -> new State(clock.getAsLong(), state == null ? 0 : state.nextPause(), 0));
    }

    void failed(String key) {
        var now = clock.getAsLong();
        states.compute(key, (k, state) -> {
            if (state == null || now - state.since() >= STABLE_MS) {
                return new State(now, FIRST_WAIT_MS, 0);
            }
            return new State(now, Math.min(Math.max(state.nextPause(), FIRST_WAIT_MS / 2) * 2, MAX_WAIT_MS), state.nextPause());
        });
    }

    boolean due(String key) {
        var state = states.get(key);
        return state == null || clock.getAsLong() - state.since() >= state.pause();
    }

    void forget(String key) {
        states.remove(key);
    }

    /**
     * @param since     when it last connected or failed
     * @param nextPause how long to wait after the next failure, if that comes soon; 0 when it has not failed yet
     * @param pause     how long after {@code since} it may be opened
     */
    private record State(long since, long nextPause, long pause) {
    }
}
