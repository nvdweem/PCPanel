package com.getpcpanel.integration.keyboard.platform.osx;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.platform.MacBuild;
import com.getpcpanel.shortcuts.KeyCombo;
import com.getpcpanel.shortcuts.ModifierKeys;
import com.getpcpanel.shortcuts.ShortcutKeys;
import com.getpcpanel.util.concurrent.AppThreads;
import com.getpcpanel.util.tray.mac.MacMainThread;
import com.sun.jna.Callback;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * Global shortcuts through Carbon's hot keys, which need no permission, unlike an event tap. macOS reports them in the event loop on
 * the first thread, the one of the menu bar icon, and that is also where they are asked for.
 */
@Log4j2
@ApplicationScoped
@MacBuild
class OsxShortcutKeys implements ShortcutKeys {
    /** {@code EventHandlerProcPtr}. */
    interface HotKeyHandler extends Callback {
        int invoke(Pointer nextHandler, Pointer event, Pointer userData);
    }

    private record Registered(int number, KeyCombo combo, Pointer hotKey) {
    }

    private static final int SIGNATURE = code("PCPl");
    private static final int KEYBOARD = code("keyb"); // kEventClassKeyboard
    private static final int PRESSED = 5; // kEventHotKeyPressed
    private static final int RELEASED = 6; // kEventHotKeyReleased
    private static final int DIRECT_OBJECT = code("----"); // kEventParamDirectObject
    private static final int HOT_KEY_ID = code("hkid"); // typeEventHotKeyID
    private static final Duration MAIN_THREAD_TIMEOUT = Duration.ofSeconds(5);
    private static final long RETRY_MS = 1_000;
    private static final int RETRIES = 60;

    private volatile List<Wanted> wanted = List.of();
    private volatile boolean paused;
    @Nullable private volatile Listener listener;
    private final Map<String, State> states = new ConcurrentHashMap<>();
    @Nullable private ScheduledExecutorService worker;

    // Changed on the main thread only.
    private final Map<String, Registered> registered = new ConcurrentHashMap<>();
    @Nullable private HotKeyHandler handler; // held: macOS only has the function's address
    private int nextNumber;

    @Override
    public synchronized void apply(List<Wanted> next, Listener receiver) {
        listener = receiver;
        wanted = next;
        states.keySet().retainAll(next.stream().map(Wanted::id).toList());
        if (worker == null && next.isEmpty()) {
            return;
        }
        update(0);
    }

    @Override
    public synchronized void pause(boolean on) {
        paused = on;
        if (worker != null) {
            update(0);
        }
    }

    /** The event loop starts after the settings are read, so early on this has to wait for it. */
    private synchronized void update(int attempt) {
        if (worker == null) {
            worker = Executors.newSingleThreadScheduledExecutor(AppThreads.factory("shortcut-keys", true));
        }
        worker.schedule(() -> {
            try {
                if (!MacMainThread.run(this::register, MAIN_THREAD_TIMEOUT)) {
                    if (attempt < RETRIES) {
                        update(attempt + 1);
                    } else {
                        log.warn("No shortcuts: they need the menu bar icon's event loop");
                        wanted.forEach(want -> states.put(want.id(), State.UNAVAILABLE));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.error("The shortcuts could not be set", e);
            }
        }, attempt == 0 ? 0 : RETRY_MS, TimeUnit.MILLISECONDS);
    }

    @Override
    public State state(String id) {
        return states.getOrDefault(id, State.ACTIVE);
    }

    /** For tests. */
    int registeredCount() {
        return registered.size();
    }

    private void register() {
        var carbon = NativeLibrary.getInstance("Carbon");
        var target = carbon.getFunction("GetEventDispatcherTarget").invokePointer(new Object[0]);
        if (handler == null) {
            install(carbon, target);
        }
        var now = paused ? List.<Wanted>of() : wanted;
        for (var id : Set.copyOf(registered.keySet())) {
            var current = registered.get(id);
            if (now.stream().noneMatch(want -> want.id().equals(id) && want.combo().equals(current.combo()))) {
                carbon.getFunction("UnregisterEventHotKey").invokeInt(new Object[] { current.hotKey() });
                registered.remove(id);
            }
        }
        for (var want : now) {
            if (registered.containsKey(want.id())) {
                continue;
            }
            var key = OsxKeyLayout.keyCode(want.combo().key());
            var hotKey = new PointerByReference();
            nextNumber++;
            // An EventHotKeyID is two 32-bit numbers, passed by value as one 64-bit register.
            var hotKeyId = (long) nextNumber << 32 | SIGNATURE & 0xFFFFFFFFL;
            var error = key < 0 ? -1 : carbon.getFunction("RegisterEventHotKey").invokeInt(new Object[] { (int) key, modifiers(want.combo().modifiers()), hotKeyId, target, 0, hotKey });
            if (error == 0) {
                registered.put(want.id(), new Registered(nextNumber, want.combo(), hotKey.getValue()));
                states.put(want.id(), State.ACTIVE);
            } else {
                log.info("macOS refused a shortcut (error {})", error);
                states.put(want.id(), State.TAKEN);
            }
        }
    }

    private void install(NativeLibrary carbon, Pointer target) {
        HotKeyHandler created = (next, event, userData) -> {
            try {
                onEvent(event);
            } catch (Throwable t) { // NOSONAR - it must not reach the event loop
                log.error("A shortcut failed", t);
            }
            return 0;
        };
        var kinds = new Memory(16);
        kinds.write(0, new int[] { KEYBOARD, PRESSED, KEYBOARD, RELEASED }, 0, 4);
        var error = carbon.getFunction("InstallEventHandler").invokeInt(new Object[] { target, created, 2L, kinds, null, null });
        if (error != 0) {
            throw new IllegalStateException("macOS takes no handler for shortcuts (error " + error + ")");
        }
        handler = created;
    }

    private void onEvent(Pointer event) {
        var carbon = NativeLibrary.getInstance("Carbon");
        var id = new Memory(8);
        if (carbon.getFunction("GetEventParameter").invokeInt(new Object[] { event, DIRECT_OBJECT, HOT_KEY_ID, null, 8L, null, id }) != 0 || id.getInt(0) != SIGNATURE) {
            return;
        }
        var pressed = carbon.getFunction("GetEventKind").invokeInt(new Object[] { event }) == PRESSED;
        var receiver = listener;
        var shortcut = registered.entrySet().stream().filter(entry -> entry.getValue().number() == id.getInt(4)).map(Map.Entry::getKey).findFirst().orElse(null);
        if (receiver == null || shortcut == null) {
            return;
        }
        if (pressed) {
            receiver.pressed(shortcut);
        } else {
            receiver.released(shortcut);
        }
    }

    static int modifiers(Set<Modifier> modifiers) {
        var result = 0;
        for (var modifier : modifiers) {
            result |= switch (modifier) {
                case META -> 0x100; // cmdKey
                case SHIFT -> 0x200;
                case ALT -> 0x800; // optionKey
                case CTRL -> 0x1000;
            };
        }
        return result;
    }

    /** A {@code FourCharCode}. */
    static int code(String text) {
        return text.charAt(0) << 24 | text.charAt(1) << 16 | text.charAt(2) << 8 | text.charAt(3);
    }

    @Override
    public ModifierKeys modifierKeys() {
        return new OsxModifierKeys();
    }

    /** macOS drops the hot keys along with the process. */
    @Override
    public synchronized void close() {
        if (worker != null) {
            worker.shutdownNow();
        }
    }
}
