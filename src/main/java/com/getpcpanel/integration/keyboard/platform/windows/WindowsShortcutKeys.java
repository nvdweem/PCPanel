package com.getpcpanel.integration.keyboard.platform.windows;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.platform.WindowsBuild;
import com.getpcpanel.shortcuts.KeyCombo;
import com.getpcpanel.shortcuts.ModifierKeys;
import com.getpcpanel.shortcuts.ShortcutKeys;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.platform.win32.WinUser.MSG;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * Global shortcuts through {@code RegisterHotKey}. Windows ties them to the thread that asked, so one thread asks for them and waits
 * for their messages. It tells only of the press; while a key is down that thread looks every few milliseconds whether it still is.
 */
@Log4j2
@ApplicationScoped
@WindowsBuild
class WindowsShortcutKeys implements ShortcutKeys {
    private static final int WM_WAKE = 0x8000; // WM_APP
    private static final int MOD_NOREPEAT = 0x4000;
    private static final int LAST_ID = 0xBFFF; // Windows leaves the ones above to DLLs
    private static final long HELD_CHECK_MS = 10;
    private static final int SCAN_CODE_TO_KEY = 1; // MAPVK_VSC_TO_VK

    /** Where punctuation is on the keyboard, named after the US layout: another layout has other virtual keys there. */
    private static final Map<String, Integer> SCAN_CODES = Map.ofEntries(Map.entry("MINUS", 0x0C), Map.entry("EQUALS", 0x0D), Map.entry("OPEN_BRACKET", 0x1A),
            Map.entry("CLOSE_BRACKET", 0x1B), Map.entry("SEMICOLON", 0x27), Map.entry("QUOTE", 0x28), Map.entry("BACK_QUOTE", 0x29), Map.entry("BACK_SLASH", 0x2B),
            Map.entry("COMMA", 0x33), Map.entry("PERIOD", 0x34), Map.entry("SLASH", 0x35));

    private record Registered(int number, KeyCombo combo, int key) {
    }

    private volatile List<Wanted> wanted = List.of();
    private volatile boolean paused;
    @Nullable private volatile Listener listener;
    private final Map<String, State> states = new ConcurrentHashMap<>();
    @Nullable private Thread thread;
    private volatile int threadId;

    private final Queue<CountDownLatch> settled = new ConcurrentLinkedQueue<>();

    // Used by the shortcut thread only.
    private final Map<String, Registered> registered = new HashMap<>();
    private final Map<String, Integer> down = new HashMap<>();
    private int nextNumber;

    @Override
    public synchronized void apply(List<Wanted> next, Listener receiver) {
        listener = receiver;
        wanted = next;
        states.keySet().retainAll(next.stream().map(Wanted::id).toList());
        if (thread == null && !next.isEmpty()) {
            var ready = new CountDownLatch(1);
            thread = new Thread(() -> run(ready), "shortcut-keys");
            thread.setDaemon(true);
            thread.start();
            try {
                ready.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } else {
            wake();
        }
    }

    @Override
    public void pause(boolean on) {
        paused = on;
        wake();
    }

    private void wake() {
        if (threadId != 0) {
            User32.INSTANCE.PostThreadMessage(threadId, WM_WAKE, null, null);
        }
    }

    @Override
    public State state(String id) {
        return states.getOrDefault(id, State.ACTIVE);
    }

    /** For tests: sends the message of a press without the keys. */
    void press(int number) {
        User32.INSTANCE.PostThreadMessage(threadId, WinUser.WM_HOTKEY, new WPARAM(number), null);
    }

    /** For tests: waits until everything asked of the thread is done. */
    void settle() throws InterruptedException {
        var done = new CountDownLatch(1);
        settled.add(done);
        wake();
        done.await();
    }

    private void run(CountDownLatch ready) {
        var message = new MSG();
        try {
            User32.INSTANCE.PeekMessage(message, null, WM_WAKE, WM_WAKE, 0); // makes the thread's message queue
            threadId = Kernel32.INSTANCE.GetCurrentThreadId();
        } finally {
            ready.countDown();
        }
        register();
        var waiting = new ArrayDeque<String>();
        while (next(message)) {
            if (message.message == WM_WAKE) {
                register();
                for (var done = settled.poll(); done != null; done = settled.poll()) {
                    done.countDown();
                }
            } else if (message.message == WinUser.WM_HOTKEY) {
                var number = message.wParam.intValue();
                registered.forEach((id, hotKey) -> {
                    if (hotKey.number() == number) {
                        waiting.add(id);
                    }
                });
                while (!waiting.isEmpty()) {
                    press(waiting.poll());
                }
            }
        }
        threadId = 0;
        wanted = List.of();
        register();
    }

    /** Waits for a message, while telling of the keys that come up; false when the thread is to end. */
    private boolean next(MSG message) {
        while (!down.isEmpty()) {
            if (User32.INSTANCE.PeekMessage(message, null, 0, 0, 1)) {
                return message.message != WinUser.WM_QUIT;
            }
            checkReleased();
            try {
                Thread.sleep(HELD_CHECK_MS);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return User32.INSTANCE.GetMessage(message, null, 0, 0) > 0;
    }

    private void press(String id) {
        down.put(id, registered.get(id).key());
        tell(id, true);
    }

    private void checkReleased() {
        for (var id : List.copyOf(down.keySet())) {
            if ((User32.INSTANCE.GetAsyncKeyState(down.get(id)) & 0x8000) == 0) {
                down.remove(id);
                tell(id, false);
            }
        }
    }

    private void tell(String id, boolean pressed) {
        var receiver = listener;
        if (receiver == null) {
            return;
        }
        try {
            if (pressed) {
                receiver.pressed(id);
            } else {
                receiver.released(id);
            }
        } catch (RuntimeException e) { // the other shortcuts must go on
            log.error("A shortcut failed", e);
        }
    }

    /** Asks Windows for the shortcuts it doesn't have yet, and gives back those no longer wanted. */
    private void register() {
        var now = paused ? List.<Wanted>of() : wanted;
        var keep = new HashSet<Wanted>(now);
        for (var id : Set.copyOf(registered.keySet())) {
            var current = registered.get(id);
            if (keep.stream().noneMatch(want -> want.id().equals(id) && want.combo().equals(current.combo()))) {
                User32.INSTANCE.UnregisterHotKey(null, current.number());
                registered.remove(id);
            }
        }
        for (var want : now) {
            if (registered.containsKey(want.id())) {
                continue;
            }
            var key = virtualKey(want.combo().key());
            nextNumber = nextNumber % LAST_ID + 1;
            if (key != 0 && User32.INSTANCE.RegisterHotKey(null, nextNumber, modifiers(want.combo().modifiers()) | MOD_NOREPEAT, key)) {
                registered.put(want.id(), new Registered(nextNumber, want.combo(), key));
                states.put(want.id(), State.ACTIVE);
            } else {
                log.info("Windows refused a shortcut (error {})", key == 0 ? "unknown key" : Native.getLastError());
                states.put(want.id(), State.TAKEN);
            }
        }
    }

    static int modifiers(Set<Modifier> modifiers) {
        var result = 0;
        for (var modifier : modifiers) {
            result |= switch (modifier) {
                case ALT -> WinUser.MOD_ALT;
                case CTRL -> WinUser.MOD_CONTROL;
                case SHIFT -> WinUser.MOD_SHIFT;
                case META -> WinUser.MOD_WIN;
            };
        }
        return result;
    }

    private static int virtualKey(String key) {
        var scanCode = SCAN_CODES.get(key);
        var here = scanCode == null ? 0 : NativeLibrary.getInstance("user32").getFunction("MapVirtualKeyW").invokeInt(new Object[] { scanCode, SCAN_CODE_TO_KEY });
        return here != 0 ? here : WindowsKeyboard.keyVk(key);
    }

    @Override
    public ModifierKeys modifierKeys() {
        return new WindowsModifierKeys();
    }

    @Override
    public synchronized void close() {
        if (threadId != 0) {
            User32.INSTANCE.PostThreadMessage(threadId, WinUser.WM_QUIT, null, null);
        }
    }
}
