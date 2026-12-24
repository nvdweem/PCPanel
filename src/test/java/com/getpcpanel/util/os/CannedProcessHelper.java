package com.getpcpanel.util.os;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

/**
 * A {@link ProcessHelper} that answers each command line itself, without starting a process, for tests of what is asked
 * and how the answer is read. {@link FakeProcess} is for tests of the process handling itself.
 */
public abstract class CannedProcessHelper extends ProcessHelper {
    /** What {@code line} prints; null exits 1 without output, as a tool that found nothing does. */
    @Nullable
    protected abstract String answer(String line);

    @Override
    public Result run(Duration timeout, String... command) {
        return run(timeout, Map.of(), command);
    }

    @Override
    public Result run(Duration timeout, Map<String, String> env, String... command) {
        var answer = answer(String.join(" ", command));
        return new Result(false, answer == null ? 1 : 0, answer == null ? List.of() : answer.lines().toList(), List.of());
    }

    @Override
    protected ProcessBuilder builder(String... command) {
        throw new AssertionError("No canned answer for a started process: " + String.join(" ", command));
    }
}
