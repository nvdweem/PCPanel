package com.getpcpanel.platform.process;

import java.util.concurrent.TimeUnit;

/**
 * Decides when failing to find the focused window means this desktop cannot do it, which the user is told once. A single
 * failure says little, so it takes failures for {@link #PERSISTS_NANOS} on end, without one success since the app started.
 */
final class FocusFailures {
    static final long PERSISTS_NANOS = TimeUnit.SECONDS.toNanos(10);

    private boolean everResolved;
    private boolean told;
    private boolean failing;
    private long failingSince;

    synchronized void resolved() {
        everResolved = true;
        failing = false;
    }

    /** The tool answered without naming a window, which may just mean that none is focused. */
    synchronized void inconclusive() {
        failing = false;
    }

    /** Whether to tell the user now. */
    synchronized boolean failed(long now) {
        if (everResolved || told) {
            return false;
        }
        if (!failing) {
            failing = true;
            failingSince = now;
            return false;
        }
        told = now - failingSince >= PERSISTS_NANOS;
        return told;
    }
}
