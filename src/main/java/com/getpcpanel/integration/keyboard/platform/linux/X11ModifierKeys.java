package com.getpcpanel.integration.keyboard.platform.linux;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.shortcuts.ModifierKeys;

import dev.niels.x11.X11Client;
import dev.niels.x11.X11Exception;
import dev.niels.x11.X11KeyState;
import lombok.extern.log4j.Log4j2;

/** Asks the X server for the state of the keys, over a connection of its own. Taking the keys would keep longer combinations from other programs. */
@Log4j2
class X11ModifierKeys implements ModifierKeys {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final long RETRY_NANOS = Duration.ofSeconds(10).toNanos();

    @Nullable private X11Client client;
    @Nullable private X11KeyState state;
    private long triedAt = System.nanoTime() - RETRY_NANOS;

    @Override
    @Nullable
    public Set<Modifier> held() {
        try {
            if (!connected()) {
                return null;
            }
            var mask = state.modifiers();
            var result = EnumSet.noneOf(Modifier.class);
            for (var modifier : Modifier.values()) {
                if ((mask & X11ShortcutKeys.modifiers(Set.of(modifier))) != 0) {
                    result.add(modifier);
                }
            }
            return result;
        } catch (X11Exception e) {
            log.warn("The X server doesn't tell which keys are down: {}", e.getMessage());
            close();
            return null;
        }
    }

    @Override
    public boolean otherKey() {
        try {
            return state == null || state.otherDown();
        } catch (X11Exception e) {
            close();
            return true;
        }
    }

    private boolean connected() throws X11Exception {
        if (client != null && client.isOpen()) {
            return true;
        }
        if (System.nanoTime() - triedAt < RETRY_NANOS) {
            return false;
        }
        triedAt = System.nanoTime();
        client = X11Client.connect(TIMEOUT);
        state = client.keyState();
        return true;
    }

    @Override
    public void close() {
        if (client != null) {
            client.close();
            client = null;
            state = null;
        }
    }
}
