package com.getpcpanel.integration.keyboard.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.parallel.Isolated;

import com.getpcpanel.shortcuts.ModifierShortcutsDesktopCheck;
import com.getpcpanel.shortcuts.ModifierShortcutsDesktopCheck.Key;
import com.getpcpanel.shortcuts.ModifierShortcutsDesktopCheck.Step;
import com.sun.jna.NativeLibrary;
import com.sun.jna.platform.win32.User32;

/** Presses real keys, so nobody should be typing meanwhile. */
@Isolated
@EnabledOnOs(OS.WINDOWS)
@EnabledIfSystemProperty(named = "pcpanel.shortcuttest", matches = "true")
class WindowsModifierKeysDesktopTest {
    @Test
    void seesWhatIsPressed() throws Exception {
        ModifierShortcutsDesktopCheck.check(new WindowsModifierKeys(), WindowsModifierKeysDesktopTest::press);
    }

    @Test
    void altGrIsNotCtrlAndAlt() throws Exception {
        var keys = new WindowsModifierKeys();
        keys.held();
        press(List.of(new Step(Key.CTRL, true, 0), new Step(Key.ALT_GR, true, 30))); // as Windows reports AltGr
        try {
            assertEquals(Set.of(), keys.held());
        } finally {
            press(List.of(new Step(Key.ALT_GR, false, 0), new Step(Key.CTRL, false, 0)));
        }
    }

    /** With no other key than Ctrl, Alt and Win, the Start menu could open once Win comes up. */
    @Test
    void theStartMenuStaysClosed() throws Exception {
        var closed = inFront();
        press(List.of(new Step(Key.WIN, true, 60), new Step(Key.WIN, false, 1_500)));
        assertNotEquals(closed, inFront(), "Win alone opens it");
        press(List.of(new Step(Key.WIN, true, 60), new Step(Key.WIN, false, 1_500)));
        for (var order : List.of(List.of(Key.CTRL, Key.WIN, Key.ALT), List.of(Key.CTRL, Key.ALT, Key.WIN), List.of(Key.WIN, Key.CTRL, Key.ALT))) {
            var before = inFront();
            for (var key : order) {
                press(List.of(new Step(key, true, 40)));
            }
            for (var key : order.reversed()) {
                press(List.of(new Step(key, false, 40)));
            }
            Thread.sleep(1_500);
            assertEquals(before, inFront(), order.toString());
        }
    }

    private static String inFront() {
        var name = new char[256];
        var window = User32.INSTANCE.GetForegroundWindow();
        return window == null ? "" : new String(name, 0, User32.INSTANCE.GetClassName(window, name, name.length));
    }

    private static void press(List<Step> steps) throws InterruptedException {
        var keyEvent = NativeLibrary.getInstance("user32").getFunction("keybd_event");
        for (var step : steps) {
            var key = switch (step.key()) {
                case CTRL -> 0xA2;
                case ALT -> 0xA4;
                case ALT_GR -> 0xA5;
                case WIN -> 0x5B;
                case K -> 0x4B;
            };
            var extended = step.key() == Key.WIN || step.key() == Key.ALT_GR ? 1 : 0;
            keyEvent.invokeVoid(new Object[] { (byte) key, (byte) 0, extended | (step.down() ? 0 : 2), null });
            Thread.sleep(step.millis());
        }
    }
}
