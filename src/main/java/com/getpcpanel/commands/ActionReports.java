package com.getpcpanel.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * How actions went that finish after they ran, such as a request to Home Assistant, in words. Kept only while someone
 * {@link #listen}s: an agent that tries out a control.
 */
public final class ActionReports {
    private static final Set<Listening> LISTENING = ConcurrentHashMap.newKeySet();

    private ActionReports() {
    }

    /** Called by an action on the thread it runs on; {@code outcome} gives a sentence once it is known. */
    public static void report(CompletableFuture<String> outcome) {
        LISTENING.forEach(l -> l.outcomes.add(outcome));
    }

    public static void report(String outcome) {
        report(CompletableFuture.completedFuture(outcome));
    }

    public static Listening listen() {
        var result = new Listening();
        LISTENING.add(result);
        return result;
    }

    /** What actions report from {@link #listen} until it is closed. */
    public static final class Listening implements AutoCloseable {
        private final List<CompletableFuture<String>> outcomes = new CopyOnWriteArrayList<>();

        private Listening() {
        }

        /** The outcomes so far, each waited for until {@code millis} have passed for all of them together. */
        public List<String> outcomes(long millis) {
            var deadline = System.currentTimeMillis() + millis;
            var result = new ArrayList<String>();
            for (var outcome : outcomes) {
                try {
                    result.add(outcome.get(Math.max(0, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS));
                } catch (TimeoutException e) {
                    result.add("no answer yet, so it isn't known whether it worked");
                } catch (ExecutionException e) {
                    result.add("it failed: " + e.getCause().getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return result;
                }
            }
            return result.stream().distinct().toList();
        }

        @Override
        public void close() {
            LISTENING.remove(this);
        }
    }
}
