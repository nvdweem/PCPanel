package com.getpcpanel.platform.process;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

import com.getpcpanel.util.os.ProcessHelper;

/**
 * Runs kdotool one at a time. Every kdotool call loads a script of its own into KWin, and calls that overlap can lose
 * theirs: kdotool then fails with {@code No such object path '/Scripting/Script<n>'} or reports nothing.
 */
public final class Kdotool {
    private static final ReentrantLock ONE_AT_A_TIME = new ReentrantLock(true);

    private Kdotool() {
    }

    /** {@code timeout} covers the call itself, not the wait for the one before it. */
    public static ProcessHelper.Result run(ProcessHelper processes, Duration timeout, Map<String, String> env, String... command)
            throws IOException, InterruptedException {
        ONE_AT_A_TIME.lockInterruptibly();
        try {
            return processes.run(timeout, env, command);
        } finally {
            ONE_AT_A_TIME.unlock();
        }
    }
}
