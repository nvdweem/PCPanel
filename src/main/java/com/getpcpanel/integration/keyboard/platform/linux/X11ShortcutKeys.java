package com.getpcpanel.integration.keyboard.platform.linux;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.shortcuts.KeyCombo;
import com.getpcpanel.shortcuts.ModifierKeys;
import com.getpcpanel.shortcuts.ShortcutKeys;
import com.getpcpanel.util.concurrent.AppThreads;

import dev.niels.x11.X11Client;
import dev.niels.x11.X11Exception;
import dev.niels.x11.X11KeyGrabs;
import lombok.extern.log4j.Log4j2;

/** Global shortcuts in an X11 session, where a program can take keys from all others. */
@Log4j2
class X11ShortcutKeys implements ShortcutKeys {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    /** Where digits and punctuation are on the keyboard, named after the US layout: another layout has other characters there. */
    private static final Map<String, Integer> KEYCODES = keycodes();

    private record Keys(int keycode, int modifiers) {
    }

    /** Called with {@code this} locked, from the X11 client's thread or the worker. */
    private final Map<String, Keys> grabbed = new HashMap<>();
    private final Map<String, Integer> down = new HashMap<>();
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(AppThreads.factory("shortcut-keys", true));
    /** Tells of presses and releases, so that the client's thread goes on reading. */
    private final ExecutorService teller = Executors.newSingleThreadExecutor(AppThreads.factory("shortcut-presses", true));
    private volatile List<Wanted> wanted = List.of();
    private volatile boolean paused;
    @Nullable private volatile Listener listener;
    @Nullable private X11Client client;
    @Nullable private X11KeyGrabs grabs;

    @Override
    public void apply(List<Wanted> next, Listener receiver) {
        listener = receiver;
        wanted = next;
        worker.execute(this::update);
    }

    @Override
    public void pause(boolean on) {
        paused = on;
        worker.execute(this::update);
    }

    @Override
    public State state(String id) {
        return states.getOrDefault(id, State.ACTIVE);
    }

    private void update() {
        var now = paused ? List.<Wanted>of() : wanted;
        try {
            if (client == null || !client.isOpen()) {
                if (now.isEmpty()) {
                    return;
                }
                synchronized (this) {
                    grabbed.clear();
                }
                client = X11Client.connect(TIMEOUT);
                grabs = client.keyGrabs(this::onKey);
            }
            register(grabs, now);
        } catch (X11Exception e) {
            log.warn("The X server takes no shortcuts: {}", e.getMessage());
            now.forEach(want -> states.put(want.id(), State.UNAVAILABLE));
        }
    }

    private void register(X11KeyGrabs keys, List<Wanted> now) throws X11Exception {
        var next = new HashMap<String, Keys>();
        now.forEach(want -> next.put(want.id(), new Keys(keycode(keys, want.combo()), modifiers(want.combo().modifiers()))));
        Set<String> had;
        synchronized (this) {
            had = Set.copyOf(grabbed.keySet());
        }
        for (var id : had) {
            Keys current;
            synchronized (this) {
                current = grabbed.get(id);
                if (current.equals(next.get(id))) {
                    continue;
                }
                grabbed.remove(id);
            }
            keys.release(current.keycode(), current.modifiers());
        }
        for (var want : now) {
            if (had.contains(want.id()) && isGrabbed(want.id())) {
                continue;
            }
            var wants = next.get(want.id());
            var got = wants.keycode() != 0 && keys.grab(wants.keycode(), wants.modifiers());
            if (got) {
                synchronized (this) {
                    grabbed.put(want.id(), wants);
                }
            }
            states.put(want.id(), got ? State.ACTIVE : State.TAKEN);
        }
    }

    private synchronized boolean isGrabbed(String id) {
        return grabbed.containsKey(id);
    }

    private synchronized void onKey(boolean pressed, int keycode, int modifiers) {
        var receiver = listener;
        if (receiver == null) {
            return;
        }
        if (pressed) {
            grabbed.forEach((id, keys) -> {
                if (keys.keycode() == keycode && keys.modifiers() == modifiers && down.putIfAbsent(id, keycode) == null) {
                    teller.execute(() -> receiver.pressed(id));
                }
            });
        } else { // whatever became of the modifiers meanwhile
            down.entrySet().removeIf(held -> {
                if (held.getValue() != keycode) {
                    return false;
                }
                teller.execute(() -> receiver.released(held.getKey()));
                return true;
            });
        }
    }

    private static int keycode(X11KeyGrabs keys, KeyCombo combo) {
        var place = KEYCODES.get(combo.key());
        return place != null ? place : keys.keycode((int) LinuxKeyboard.keysym(combo.key()));
    }

    static int modifiers(Set<Modifier> modifiers) {
        var result = 0;
        for (var modifier : modifiers) {
            result |= switch (modifier) {
                case CTRL -> X11KeyGrabs.CONTROL;
                case SHIFT -> X11KeyGrabs.SHIFT;
                case ALT -> X11KeyGrabs.ALT;
                case META -> X11KeyGrabs.SUPER;
            };
        }
        return result;
    }

    private static Map<String, Integer> keycodes() {
        var result = new HashMap<>(Map.of("MINUS", 20, "EQUALS", 21, "OPEN_BRACKET", 34, "CLOSE_BRACKET", 35, "SEMICOLON", 47, "QUOTE", 48, "BACK_QUOTE", 49));
        result.putAll(Map.of("BACK_SLASH", 51, "COMMA", 59, "PERIOD", 60, "SLASH", 61, "0", 19));
        for (var digit = 1; digit <= 9; digit++) {
            result.put(String.valueOf(digit), 9 + digit);
        }
        return result;
    }

    @Override
    public ModifierKeys modifierKeys() {
        return new X11ModifierKeys();
    }

    @Override
    public void close() {
        worker.shutdownNow();
        teller.shutdownNow();
        var open = client;
        if (open != null) {
            open.close(); // the server gives the keys back
        }
    }
}
