package com.getpcpanel.shortcuts;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.shortcuts.ShortcutKeys.Listener;
import com.getpcpanel.shortcuts.ShortcutKeys.Wanted;

import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Shortcuts of only Ctrl, Shift, Alt and Win. Such a combination is also how longer ones begin, so it counts once it was held for
 * {@link #HOLD_MS}, or when all keys come up before that, and never once another key or a mouse button went down with it.
 */
@Log4j2
class ModifierShortcuts implements AutoCloseable {
    static final long HOLD_MS = 250;
    private static final long LOOK_MS = 15;

    private final ModifierKeys keys;
    private final Listener listener;
    private volatile List<Wanted> wanted = List.of();
    private volatile boolean paused;
    @Nullable private Thread thread;

    // Used by the thread only.
    /** All that were down together since the first of them went down. */
    private Set<Modifier> together = EnumSet.noneOf(Modifier.class);
    private long completeSince;
    private boolean shrinking;
    /** Nothing counts until all keys have come up. */
    private boolean over = true;
    @Nullable private Wanted running;

    ModifierShortcuts(ModifierKeys keys, Listener listener) {
        this.keys = keys;
        this.listener = listener;
    }

    synchronized void apply(List<Wanted> next) {
        wanted = List.copyOf(next);
        follow();
    }

    synchronized void pause(boolean on) {
        paused = on;
        follow();
    }

    private void follow() {
        if (thread == null && isNeeded()) {
            thread = new Thread(this::run, "modifier-shortcuts");
            thread.setDaemon(true);
            thread.start();
        }
        notifyAll();
    }

    private boolean isNeeded() {
        return !paused && !wanted.isEmpty();
    }

    private void run() {
        try {
            while (true) {
                synchronized (this) {
                    while (!isNeeded()) {
                        end();
                        wait();
                    }
                }
                step(System.nanoTime() / 1_000_000);
                Thread.sleep(LOOK_MS);
            }
        } catch (InterruptedException e) {
            // closed
        } finally {
            keys.close();
        }
    }

    /** Forgets the keys that are down; the service has already let go of what ran. */
    private void end() {
        running = null;
        over = true;
    }

    void step(long now) {
        var held = keys.held();
        if (held == null) { // what the keys do is unknown, so this is no letting go of a short press
            release();
            over = true;
            return;
        }
        if (running != null) {
            if (!held.containsAll(running.combo().modifiers())) {
                release();
            }
            return;
        }
        if (held.isEmpty()) {
            if (!over && !together.isEmpty() && !keys.otherKey()) {
                press();
                release();
            }
            together = EnumSet.noneOf(Modifier.class);
            shrinking = false;
            over = false;
            return;
        }
        if (over) {
            return;
        }
        if (keys.otherKey()) {
            over = true;
        } else if (!together.containsAll(held) || shrinking && held.equals(together)) {
            over = shrinking || !held.containsAll(together); // some came up and others went down: no combination held at once
            together = EnumSet.copyOf(held);
            completeSince = now;
        } else if (!held.equals(together)) {
            shrinking = true;
        } else if (now - completeSince >= HOLD_MS) {
            press();
            over = true;
        }
    }

    private void press() {
        running = StreamEx.of(wanted).findFirst(want -> want.combo().modifiers().equals(together)).orElse(null);
        if (running != null) {
            tell(running.id(), true);
        }
    }

    private void release() {
        if (running != null) {
            tell(running.id(), false);
            running = null;
        }
    }

    private void tell(String id, boolean pressed) {
        try {
            if (pressed) {
                listener.pressed(id);
            } else {
                listener.released(id);
            }
        } catch (RuntimeException e) { // the other shortcuts must go on
            log.error("A shortcut failed", e);
        }
    }

    @Override
    public synchronized void close() {
        if (thread != null) {
            thread.interrupt();
        } else {
            keys.close();
        }
    }
}
