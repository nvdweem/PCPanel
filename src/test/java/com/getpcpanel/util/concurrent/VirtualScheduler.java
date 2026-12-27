package com.getpcpanel.util.concurrent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Single-threaded scheduler stub on a virtual clock: {@code schedule} records the task and
 * {@link #advanceMillis} moves time forward, running every task that comes due (in due order) on
 * the test thread. {@code execute} runs its work at once. Only what the
 * code under test uses is implemented.
 */
public final class VirtualScheduler implements ScheduledExecutorService {
    private final List<VirtualTask> tasks = new ArrayList<>();
    private long nowNanos;
    private boolean shutdown;

    /** The virtual time in nanoseconds. */
    public long now() {
        return nowNanos;
    }

    public void advanceMillis(long millis) {
        var target = nowNanos + TimeUnit.MILLISECONDS.toNanos(millis);
        while (true) {
            var next = tasks.stream().min(Comparator.comparingLong(t -> t.dueNanos)).orElse(null);
            if (next == null || next.dueNanos > target) {
                break;
            }
            tasks.remove(next);
            nowNanos = next.dueNanos;
            next.task.run();
        }
        nowNanos = target;
    }

    @Override public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
        if (shutdown) {
            throw new RejectedExecutionException();
        }
        var task = new VirtualTask(command, nowNanos + unit.toNanos(delay));
        tasks.add(task);
        return task;
    }

    /** Like an executor that drops its delayed tasks. */
    @Override public void shutdown() {
        shutdown = true;
        tasks.clear();
    }

    @Override public List<Runnable> shutdownNow() {
        shutdown();
        return List.of();
    }

    @Override public boolean isShutdown() {
        return shutdown;
    }

    @Override public boolean isTerminated() {
        return shutdown;
    }

    @Override public boolean awaitTermination(long timeout, TimeUnit unit) {
        return true;
    }

    @Override public void execute(Runnable command) {
        command.run();
    }

    @Override public <V> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    @Override public <T> Future<T> submit(Callable<T> task) {
        throw new UnsupportedOperationException();
    }

    @Override public <T> Future<T> submit(Runnable task, T result) {
        throw new UnsupportedOperationException();
    }

    @Override public Future<?> submit(Runnable task) {
        throw new UnsupportedOperationException();
    }

    @Override public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) {
        throw new UnsupportedOperationException();
    }

    @Override public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    @Override public <T> T invokeAny(Collection<? extends Callable<T>> tasks) {
        throw new UnsupportedOperationException();
    }

    @Override public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
        throw new UnsupportedOperationException();
    }

    private final class VirtualTask implements ScheduledFuture<Object> {
        private final Runnable task;
        private final long dueNanos;

        private VirtualTask(Runnable task, long dueNanos) {
            this.task = task;
            this.dueNanos = dueNanos;
        }

        @Override public boolean cancel(boolean mayInterruptIfRunning) {
            return tasks.remove(this);
        }

        @Override public long getDelay(TimeUnit unit) {
            return unit.convert(dueNanos - nowNanos, TimeUnit.NANOSECONDS);
        }

        @Override public int compareTo(Delayed o) {
            return Long.compare(getDelay(TimeUnit.NANOSECONDS), o.getDelay(TimeUnit.NANOSECONDS));
        }

        @Override public boolean isCancelled() {
            return false;
        }

        @Override public boolean isDone() {
            return !tasks.contains(this);
        }

        @Override public Object get() {
            throw new UnsupportedOperationException();
        }

        @Override public Object get(long timeout, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }
    }
}
