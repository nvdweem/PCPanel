package com.getpcpanel.integration.keyboard.platform.windows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.keyboard.Keyboard;
import com.getpcpanel.integration.keyboard.KeystrokeTokens;
import com.getpcpanel.integration.keyboard.KeystrokeTokens.Wheel;
import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.windows.SndCtrlWindows;
import com.getpcpanel.platform.WindowsBuild;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.Win32VK;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Windows {@link Keyboard} backend: synthesises keystrokes and media keys through
 * {@code User32.SendInput}, replacing {@link java.awt.Robot} so the native image never needs the AWT
 * windowing toolkit.
 *
 * <p>The keystroke input is the cross-platform "{@code modifier+modifier+key}" format, canonicalized by
 * {@link KeystrokeTokens} and mapped here to Win32 virtual-key codes, then posted as keydown/keyup
 * {@code KEYBDINPUT} events. A combo ending in a {@code scroll_*} token posts a {@code MOUSEINPUT} wheel notch
 * between the modifier presses and releases instead, and {@code lock} calls {@code LockWorkStation} (the
 * system drops a synthesised {@code Win+L}). Media keys post the global multimedia virtual key, except when a list of
 * preferred target apps is given: the first one running is located and sent a {@code WM_APPCOMMAND}
 * directly, so the action reaches (say) Spotify even when a browser would otherwise grab the key.
 */
@Log4j2
@ApplicationScoped
@Unremovable
@WindowsBuild
class WindowsKeyboard implements Keyboard {
    private static final int KEYEVENTF_EXTENDEDKEY = 0x0001;
    private static final int KEYEVENTF_KEYUP = 0x0002;
    private static final int KEYEVENTF_UNICODE = 0x0004;
    private static final int MOUSEEVENTF_WHEEL = 0x0800;
    private static final int MOUSEEVENTF_HWHEEL = 0x1000;
    private static final int WHEEL_DELTA = 120; // one notch
    private static final int WM_APPCOMMAND = 0x0319;
    private static final int WINDOW_WALK_LIMIT = 20_000; // safety bound on the top-level window walk

    /** AWT-VK-style token (the part after {@code VK_}) → Win32 virtual-key code, for non-trivial keys. */
    private static final Map<String, Integer> KEY_CODES = buildKeyCodes();

    /**
     * The virtual keys a keyboard reports with an {@code E0} scan-code prefix. {@code SendInput} derives
     * the scan code from the virtual key, and for these it derives the numeric-keypad twin instead —
     * {@code VK_LEFT} becomes keypad 4. Windows brackets a keypad key with a synthetic Shift release and
     * press, so a held Shift reaches the application as released and {@code Shift+Left} moves the caret
     * rather than extending the selection. The flag selects the real key.
     */
    private static final Set<Integer> EXTENDED_VKS = Set.of(
            Win32VK.VK_LEFT.code, Win32VK.VK_UP.code, Win32VK.VK_RIGHT.code, Win32VK.VK_DOWN.code,
            Win32VK.VK_HOME.code, Win32VK.VK_END.code, Win32VK.VK_PRIOR.code, Win32VK.VK_NEXT.code,
            Win32VK.VK_INSERT.code, Win32VK.VK_DELETE.code, Win32VK.VK_LWIN.code);

    @Inject
    SndCtrlWindows sndCtrl;
    /** How long a media action waits for the app it is aimed at. */
    int appCommandTimeoutMs = 1_000;

    @Override
    public void executeKeyStroke(String input) {
        if (input == null || input.contains("UNDEFINED")) {
            return;
        }
        if (KeystrokeTokens.isLock(input)) {
            lock();
            return;
        }
        var tokens = KeystrokeTokens.split(input);
        if (tokens.isEmpty()) {
            return;
        }
        var pressed = new ArrayList<Integer>();
        try {
            for (var i = 0; i < tokens.size() - 1; i++) {
                var vk = modifierVk(tokens.get(i));
                if (vk == 0) {
                    log.error("bad keystroke modifier: {}", tokens.get(i));
                } else {
                    sendVk(vk, false);
                    pressed.add(vk);
                }
            }
            var last = tokens.get(tokens.size() - 1);
            var wheel = KeystrokeTokens.wheel(last);
            var keyVk = keyVk(last);
            if (wheel.isPresent()) {
                sendWheel(wheel.get());
            } else if (keyVk == 0) {
                log.error("Unsupported Windows keystroke key '{}' in '{}'", last, input);
            } else {
                sendVk(keyVk, false);
                pressed.add(keyVk);
            }
        } catch (Throwable e) { // UnsatisfiedLinkError if user32 is somehow missing
            log.error("Unable to post Windows keystroke '{}'", input, e);
        } finally {
            // Release in reverse order so a half-finished combo never leaves a modifier stuck.
            for (var i = pressed.size() - 1; i >= 0; i--) {
                try {
                    sendVk(pressed.get(i), true);
                } catch (Throwable e) {
                    log.error("Unable to release key {}", pressed.get(i), e);
                }
            }
        }
    }

    private static void lock() {
        try {
            if (!User32.INSTANCE.LockWorkStation().booleanValue()) {
                log.error("LockWorkStation failed");
            }
        } catch (Throwable e) { // UnsatisfiedLinkError if user32 is somehow missing
            log.error("Unable to lock the workstation", e);
        }
    }

    /** Turns the vertical or horizontal mouse wheel one notch. */
    private static void sendWheel(Wheel wheel) {
        var input = new WinUser.INPUT();
        input.type = new WinDef.DWORD(WinUser.INPUT.INPUT_MOUSE);
        input.input.setType("mi");
        input.input.mi.dx = new WinDef.LONG(0);
        input.input.mi.dy = new WinDef.LONG(0);
        input.input.mi.mouseData = new WinDef.DWORD(wheelData(wheel));
        input.input.mi.dwFlags = new WinDef.DWORD(wheelFlags(wheel));
        input.input.mi.time = new WinDef.DWORD(0);
        input.input.mi.dwExtraInfo = new BaseTSD.ULONG_PTR(0);
        User32.INSTANCE.SendInput(new WinDef.DWORD(1), (WinUser.INPUT[]) input.toArray(1), input.size());
    }

    /** {@code MOUSEINPUT.dwFlags} selecting the wheel a direction turns. */
    static int wheelFlags(Wheel wheel) {
        return switch (wheel) {
            case UP, DOWN -> MOUSEEVENTF_WHEEL;
            case LEFT, RIGHT -> MOUSEEVENTF_HWHEEL;
        };
    }

    /** {@code MOUSEINPUT.mouseData} for one notch: positive scrolls up (vertical) or right (horizontal). */
    static int wheelData(Wheel wheel) {
        return switch (wheel) {
            case UP, RIGHT -> WHEEL_DELTA;
            case DOWN, LEFT -> -WHEEL_DELTA;
        };
    }

    /**
     * Types arbitrary text by posting each character as a {@code KEYEVENTF_UNICODE} event, which is
     * layout-independent (the scan code carries the UTF-16 code unit, so surrogate pairs for
     * astral-plane characters are delivered as their two code units in order). Newlines and tabs are
     * sent as real {@code VK_RETURN}/{@code VK_TAB} presses since the Unicode path does not produce them.
     */
    @Override
    public void typeText(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        try {
            for (var i = 0; i < text.length(); i++) {
                var c = text.charAt(i);
                switch (c) {
                    case '\r' -> { /* ignore; '\n' drives the newline */ }
                    case '\n' -> { sendVk(Win32VK.VK_RETURN.code, false); sendVk(Win32VK.VK_RETURN.code, true); }
                    case '\t' -> { sendVk(Win32VK.VK_TAB.code, false); sendVk(Win32VK.VK_TAB.code, true); }
                    default -> { sendUnicode(c, false); sendUnicode(c, true); }
                }
            }
        } catch (Throwable e) { // UnsatisfiedLinkError if user32 is somehow missing
            log.error("Unable to type text on Windows", e);
        }
    }

    @Override
    public void sendMediaKey(VolumeButton button, List<String> apps) {
        for (var app : apps) {
            var wnd = findAppWindow(app);
            if (wnd != null) {
                log.debug("Media '{}' → {} via WM_APPCOMMAND", button, app);
                if (!sendAppCommand(wnd, button)) {
                    log.warn("{} did not answer the media action '{}'", app, button);
                }
                return;
            }
        }
        // No preferred app running (or none configured) — let Windows route the global media key.
        sendGlobalMediaKey(button);
    }

    /**
     * Sends the media command to a window and tells whether it answered. With a time limit: actions run one at a
     * time, so an app that hangs would hold up every control.
     */
    boolean sendAppCommand(WinDef.HWND wnd, VolumeButton button) {
        var result = User32.INSTANCE.SendMessageTimeout(wnd, WM_APPCOMMAND, new WinDef.WPARAM(0), new WinDef.LPARAM(appCommand(button)),
                WinUser.SMTO_ABORTIFHUNG, appCommandTimeoutMs, null);
        return result.longValue() != 0;
    }

    /** Posts the global multimedia virtual key (routed by Windows to the foreground media session). */
    private void sendGlobalMediaKey(VolumeButton button) {
        var input = new WinUser.INPUT();
        input.type = new WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD);
        input.input.setType("ki");
        input.input.ki.wScan = new WinDef.WORD(0);
        input.input.ki.time = new WinDef.DWORD(0);
        input.input.ki.dwExtraInfo = new BaseTSD.ULONG_PTR(0);
        input.input.ki.wVk = new WinDef.WORD(mediaVk(button));
        input.input.ki.dwFlags = new WinDef.DWORD(0);  // keydown
        User32.INSTANCE.SendInput(new WinDef.DWORD(1), (WinUser.INPUT[]) input.toArray(1), input.size());
        input.input.ki.dwFlags = new WinDef.DWORD(KEYEVENTF_KEYUP);
        User32.INSTANCE.SendInput(new WinDef.DWORD(1), (WinUser.INPUT[]) input.toArray(1), input.size());
    }

    /**
     * Finds the best window to send a {@code WM_APPCOMMAND} to for a running app whose executable is
     * {@code exeName} (e.g. {@code "Spotify.exe"}, matched case-insensitively and with the {@code .exe}
     * suffix optional). Only a <em>visible, titled</em> window counts — that is the app's real main
     * window. A process can be running with only hidden helper windows (Chromium/Electron apps spawn
     * several, and a dormant {@code SpotifyLauncher.exe} shows nothing at all); sending it a
     * {@code WM_APPCOMMAND} does nothing, so such a process is treated as "no window" and the caller
     * moves on to the next preferred app. Returns null when the app is not running or has no such window.
     *
     * <p>Top-level windows are walked with {@code GetWindow}, not {@code EnumWindows}: the JNA
     * {@code EnumWindows} callback does not run in the GraalVM native image, so the callback version
     * found no window there and the media action leaked to the global key — a browser then grabbed it.
     */
    private WinDef.HWND findAppWindow(String exeName) {
        var wanted = StringUtils.removeEndIgnoreCase(StringUtils.trimToEmpty(exeName), ".exe");
        if (wanted.isEmpty()) {
            return null;
        }
        Set<Integer> pids = StreamEx.of(sndCtrl.getRunningApplications())
                .filter(ra -> ra.file() != null && StringUtils.equalsIgnoreCase(wanted, StringUtils.removeEndIgnoreCase(ra.file().getName(), ".exe")))
                .map(ISndCtrl.RunningApplication::pid)
                .toSet();
        if (pids.isEmpty()) {
            log.debug("findAppWindow('{}'): not running", exeName);
            return null;
        }
        WinDef.HWND match = null;
        var pid = new IntByReference();
        var hWnd = User32.INSTANCE.GetWindow(User32.INSTANCE.GetDesktopWindow(), new WinDef.DWORD(WinUser.GW_CHILD));
        for (var guard = 0; hWnd != null && guard < WINDOW_WALK_LIMIT; guard++) {
            User32.INSTANCE.GetWindowThreadProcessId(hWnd, pid);
            if (pids.contains(pid.getValue())
                    && User32.INSTANCE.IsWindowVisible(hWnd) && User32.INSTANCE.GetWindowTextLength(hWnd) > 0) {
                match = hWnd;
                break;
            }
            hWnd = User32.INSTANCE.GetWindow(hWnd, new WinDef.DWORD(WinUser.GW_HWNDNEXT));
        }
        log.debug("findAppWindow('{}'): pids={}, match={}", exeName, pids, match);
        return match;
    }

    private static void sendUnicode(char c, boolean keyUp) {
        var input = new WinUser.INPUT();
        input.type = new WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD);
        input.input.setType("ki");
        input.input.ki.wVk = new WinDef.WORD(0);
        input.input.ki.wScan = new WinDef.WORD(c);
        input.input.ki.time = new WinDef.DWORD(0);
        input.input.ki.dwExtraInfo = new BaseTSD.ULONG_PTR(0);
        input.input.ki.dwFlags = new WinDef.DWORD(KEYEVENTF_UNICODE | (keyUp ? KEYEVENTF_KEYUP : 0));
        User32.INSTANCE.SendInput(new WinDef.DWORD(1), (WinUser.INPUT[]) input.toArray(1), input.size());
    }

    private static void sendVk(int vk, boolean keyUp) {
        var input = new WinUser.INPUT();
        input.type = new WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD);
        input.input.setType("ki");
        input.input.ki.wScan = new WinDef.WORD(0);
        input.input.ki.time = new WinDef.DWORD(0);
        input.input.ki.dwExtraInfo = new BaseTSD.ULONG_PTR(0);
        input.input.ki.wVk = new WinDef.WORD(vk);
        input.input.ki.dwFlags = new WinDef.DWORD(vkFlags(vk, keyUp));
        User32.INSTANCE.SendInput(new WinDef.DWORD(1), (WinUser.INPUT[]) input.toArray(1), input.size());
    }

    /** {@code KEYBDINPUT.dwFlags} for one press or release of a virtual key. */
    static int vkFlags(int vk, boolean keyUp) {
        var flags = keyUp ? KEYEVENTF_KEYUP : 0;
        if (EXTENDED_VKS.contains(vk)) {
            flags |= KEYEVENTF_EXTENDEDKEY;
        }
        return flags;
    }

    /** Global multimedia virtual-key code for a media button. */
    static int mediaVk(VolumeButton button) {
        return switch (button) {
            case mute -> Win32VK.VK_VOLUME_MUTE.code;
            case next -> Win32VK.VK_MEDIA_NEXT_TRACK.code;
            case prev -> Win32VK.VK_MEDIA_PREV_TRACK.code;
            case stop -> Win32VK.VK_MEDIA_STOP.code;
            case playPause -> Win32VK.VK_MEDIA_PLAY_PAUSE.code;
        };
    }

    /** {@code APPCOMMAND_*} lParam (shifted into the high word) for a Spotify {@code WM_APPCOMMAND}. */
    private static int appCommand(VolumeButton button) {
        return switch (button) {
            case mute -> 0x80000;       // APPCOMMAND_VOLUME_MUTE
            case next -> 0xB0000;       // APPCOMMAND_MEDIA_NEXTTRACK
            case prev -> 0xC0000;       // APPCOMMAND_MEDIA_PREVIOUSTRACK
            case stop -> 0xD0000;       // APPCOMMAND_MEDIA_STOP
            case playPause -> 0xE0000;  // APPCOMMAND_MEDIA_PLAY_PAUSE
        };
    }

    /**
     * The left-hand variant of each modifier, which is what a physical keyboard reports. Applications
     * that distinguish the two sides see a synthesised combo as an ordinary one.
     */
    static int modifierVk(String mod) {
        var modifier = KeystrokeTokens.modifier(mod);
        if (modifier == null) {
            return 0;
        }
        return switch (modifier) {
            case CTRL -> Win32VK.VK_LCONTROL.code;
            case SHIFT -> Win32VK.VK_LSHIFT.code;
            case ALT -> Win32VK.VK_LMENU.code;
            case META -> Win32VK.VK_LWIN.code;
        };
    }

    static int keyVk(String token) {
        var t = KeystrokeTokens.key(token);
        if (t.length() == 1) {
            var c = t.charAt(0);
            if (c >= 'A' && c <= 'Z' || c >= '0' && c <= '9') {
                return c; // VK_A..VK_Z == 'A'..'Z', VK_0..VK_9 == '0'..'9'
            }
        }
        return KEY_CODES.getOrDefault(t, 0);
    }

    @SuppressWarnings("java:S138") // long but flat lookup table
    private static Map<String, Integer> buildKeyCodes() {
        Map<String, Integer> m = new HashMap<>();
        // Function keys (VK_F1..VK_F24 are contiguous)
        for (var i = 1; i <= 24; i++) {
            m.put("F" + i, Win32VK.VK_F1.code + (i - 1));
        }
        // Control / navigation
        m.put("ENTER", Win32VK.VK_RETURN.code); m.put("TAB", Win32VK.VK_TAB.code); m.put("SPACE", Win32VK.VK_SPACE.code);
        m.put("BACK_SPACE", Win32VK.VK_BACK.code); m.put("ESCAPE", Win32VK.VK_ESCAPE.code); m.put("ESC", Win32VK.VK_ESCAPE.code);
        m.put("DELETE", Win32VK.VK_DELETE.code); m.put("INSERT", Win32VK.VK_INSERT.code);
        m.put("HOME", Win32VK.VK_HOME.code); m.put("END", Win32VK.VK_END.code);
        m.put("PAGE_UP", Win32VK.VK_PRIOR.code); m.put("PAGE_DOWN", Win32VK.VK_NEXT.code);
        m.put("LEFT", Win32VK.VK_LEFT.code); m.put("UP", Win32VK.VK_UP.code);
        m.put("RIGHT", Win32VK.VK_RIGHT.code); m.put("DOWN", Win32VK.VK_DOWN.code);
        // Punctuation (OEM keys, US layout)
        m.put("MINUS", Win32VK.VK_OEM_MINUS.code); m.put("EQUALS", Win32VK.VK_OEM_PLUS.code);
        m.put("OPEN_BRACKET", Win32VK.VK_OEM_4.code); m.put("CLOSE_BRACKET", Win32VK.VK_OEM_6.code);
        m.put("BACK_SLASH", Win32VK.VK_OEM_5.code); m.put("SEMICOLON", Win32VK.VK_OEM_1.code);
        m.put("QUOTE", Win32VK.VK_OEM_7.code); m.put("COMMA", Win32VK.VK_OEM_COMMA.code);
        m.put("PERIOD", Win32VK.VK_OEM_PERIOD.code); m.put("SLASH", Win32VK.VK_OEM_2.code);
        m.put("BACK_QUOTE", Win32VK.VK_OEM_3.code);
        return m;
    }
}
