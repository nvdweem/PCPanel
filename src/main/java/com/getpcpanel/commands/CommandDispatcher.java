package com.getpcpanel.commands;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

@Log4j2
@ApplicationScoped
public final class CommandDispatcher {
    /**
     * How long a single command may run before it is reported as stuck. Commands execute one at a time
     * on one thread, so a command that never returns takes every dial and button on every device with
     * it — and, because it is blocked rather than throwing, it does so without a word in the log. That
     * combination is indistinguishable from "the hardware died": the UI still tracks the dials and the
     * overlay still draws, since those run on the input thread. Naming the offender is what makes such
     * a freeze diagnosable at all.
     */
    static final long STUCK_COMMAND_THRESHOLD_MS = 5_000;

    /** Null only in tests that construct the dispatcher without a container. */
    @Inject @Nullable IntegrationUseNotifier useNotifier;
    /** What waits to run, in the order it came in: a button's press before its release. Guarded by itself. */
    final Map<String, Runnable> map = Collections.synchronizedMap(new LinkedHashMap<>());
    /** The events of controls that send steps, waiting to run, by the same key as {@link #map}. */
    private final Map<String, PCPanelControlEvent> pendingSteps = new ConcurrentHashMap<>();
    final HandlerThread handler = new HandlerThread();
    private final WatchdogThread watchdog = new WatchdogThread();
    /** The command in flight, or null when the handler is idle. Written by the handler thread only. */
    @Nullable private volatile RunningCommand running;
    /** The last command the watchdog reported, compared by identity so a repeat is reported again. */
    @Nullable private volatile RunningCommand reported;

    @PostConstruct
    public void init() {
        handler.start();
        watchdog.start();
    }

    @PreDestroy
    void stop() {
        handler.doStop();
        watchdog.interrupt();
    }

    /**
     * Reports the in-flight command when it has outlived {@link #STUCK_COMMAND_THRESHOLD_MS}, once per
     * execution. Nothing is canceled: a command wedged in a native call cannot be interrupted safely,
     * so the only useful action is to say so.
     */
    boolean reportIfStuck(long nowMs) {
        var current = running;
        if (current == null || current == reported || nowMs - current.startedAtMs() < STUCK_COMMAND_THRESHOLD_MS) {
            return false;
        }
        reported = current;
        log.error("Command '{}' has not returned after {}ms. It is executed on the single command thread, so every dial and button on every device is blocked behind it and will do nothing until it returns.",
                current.key(), nowMs - current.startedAtMs());
        return true;
    }

    private record RunningCommand(String key, long startedAtMs) {
    }

    CommandDispatcher() {
    }

    public void onCommand(@Observes PCPanelControlEvent event) {
        // A startup sync replays positions rather than acting on the user's input, and integrations
        // connect on startup regardless; only real use asks an unavailable integration to reconnect.
        if (useNotifier != null && !event.initial()) {
            useNotifier.onUsed(event.cmd());
        }
        // Key by source too (not just serial+knob): a button's press and release share the same knob
        // index, so without the discriminator a quick tap could have the release overwrite the still-
        // pending press in this coalescing map and the press would be lost. The separators also remove
        // the latent serial/knob concatenation ambiguity (e.g. "AB"+1 vs "A"+"B1").
        var key = event.serialNum() + '|' + event.source() + '|' + event.knob();
        if (event.vol() != null && event.vol().steps() != null) {
            // Steps add up: a step that comes in before the previous ones ran is added to them, not put in their place.
            pendingSteps.merge(key, event, (before, next) -> next.withVol(next.vol().plusTicks(before.vol().ticks())));
            map.put(key, () -> {
                var steps = pendingSteps.remove(key);
                if (steps != null) {
                    steps.buildRunnable().run();
                }
            });
        } else {
            synchronized (map) {
                if (event.source() != PCPanelControlEvent.Source.DIAL) {
                    map.remove(key); // to the back, so press, release, press doesn't end with the release
                }
                map.put(key, event.buildRunnable());
            }
        }
        handler.doNotify();
    }

    /** Runs {@code event}'s actions in turn with the controls', though no control was used; the result is how they went. */
    public CompletableFuture<Void> run(PCPanelControlEvent event) {
        if (useNotifier != null) {
            useNotifier.onUsed(event.cmd());
        }
        var result = new CompletableFuture<Void>();
        var actions = event.buildRunnable();
        map.put("direct|" + UUID.randomUUID(), () -> { // a key of its own, so none takes another's place
            try {
                actions.run();
                result.complete(null);
            } catch (Throwable t) {
                result.completeExceptionally(t);
                throw t;
            }
        });
        handler.doNotify();
        return result;
    }

    /** Waits at most {@code millis} until no action is running or waiting to; whether that came. */
    public boolean awaitIdle(long millis) {
        var deadline = System.currentTimeMillis() + millis;
        while (!map.isEmpty() || running != null) {
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private final class HandlerThread extends Thread {
        private final Object waiter = new Object();
        private volatile boolean stopped;

        private HandlerThread() {
            super("Command Handler Thread");
            setDaemon(true);
        }

        public void doStop() {
            stopped = true;
            doNotify();
        }

        @Override
        public void run() {
            while (!stopped) {
                var cmd = takeNext();
                if (cmd == null) {
                    waitForWaiter();
                    continue;
                }
                var current = running;
                try {
                    cmd.run();
                } catch (Throwable t) {
                    log.error("Error running command", t);
                } finally {
                    running = null;
                    if (reported == current) {
                        log.warn("Command '{}' returned after {}ms; hardware control is working again.", current.key(), System.currentTimeMillis() - current.startedAtMs());
                    }
                }
            }
        }

        /** Takes the command that waited longest and marks it as running, or null when none waits. */
        @Nullable
        private Runnable takeNext() {
            synchronized (map) {
                var entries = map.entrySet().iterator();
                if (!entries.hasNext()) {
                    return null;
                }
                var next = entries.next();
                running = new RunningCommand(next.getKey(), System.currentTimeMillis()); // before it leaves the map, so awaitIdle always sees it in one of the two
                var cmd = next.getValue();
                entries.remove();
                return cmd;
            }
        }

        private void waitForWaiter() {
            try {
                synchronized (waiter) {
                    // Re-check the queue under the lock before sleeping: onCommand does map.put then
                    // doNotify, so an event that arrives between our sweep and this wait would otherwise
                    // have its notify lost and sit unprocessed until the next event.
                    if (!map.isEmpty() || stopped)
                        return;
                    waiter.wait();
                }
            } catch (InterruptedException e) {
                log.error("Interrupted", e);
            }
        }

        public void doNotify() {
            synchronized (waiter) {
                waiter.notify();
            }
        }
    }

    /** Polls the in-flight command, so a command that hangs is reported even though nothing throws. */
    private final class WatchdogThread extends Thread {
        private WatchdogThread() {
            super("Command Watchdog Thread");
            setDaemon(true);
        }

        @Override
        public void run() {
            while (!isInterrupted()) {
                try {
                    Thread.sleep(1_000);
                } catch (InterruptedException e) {
                    interrupt();
                    return;
                }
                reportIfStuck(System.currentTimeMillis());
            }
        }
    }
}
