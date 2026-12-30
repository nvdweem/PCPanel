package com.getpcpanel.device.provider.pcpanel;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class ReopenBackoffTest {
    private static final String KEY = "panel";

    @Test
    void theFirstFailureIsRetriedAtOnce() {
        var backoff = new ReopenBackoff(new AtomicLong()::get);
        backoff.connected(KEY);
        backoff.failed(KEY);
        assertTrue(backoff.due(KEY));
    }

    @Test
    void aPanelThatKeepsFailingWaitsLongerUpToTheMaximum() {
        var now = new AtomicLong();
        var backoff = new ReopenBackoff(now::get);
        backoff.connected(KEY);
        backoff.failed(KEY);
        for (var wait = ReopenBackoff.FIRST_WAIT_MS; wait < 1_000_000; wait *= 2) {
            backoff.connected(KEY);
            backoff.failed(KEY);
            now.addAndGet(Math.min(wait, ReopenBackoff.MAX_WAIT_MS) - 1);
            assertFalse(backoff.due(KEY));
            now.incrementAndGet();
            assertTrue(backoff.due(KEY));
        }
    }

    @Test
    void aConnectionThatLastedStartsOver() {
        var now = new AtomicLong();
        var backoff = new ReopenBackoff(now::get);
        for (var i = 0; i < 3; i++) {
            backoff.connected(KEY);
            backoff.failed(KEY);
        }
        assertFalse(backoff.due(KEY));

        backoff.connected(KEY);
        now.addAndGet(ReopenBackoff.STABLE_MS);
        backoff.failed(KEY);
        assertTrue(backoff.due(KEY));
    }
}
