package com.getpcpanel.integration.keyboard.platform.windows;

import java.util.EnumSet;
import java.util.Set;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.shortcuts.ModifierKeys;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;

/** Asks Windows for the state of the keys. It gives none of them while the lock screen, a question for administrator rights or a program running as administrator is in front. */
class WindowsModifierKeys implements ModifierKeys {
    private static final int LEFT_WIN = 0x5B;
    private static final int RIGHT_WIN = 0x5C;
    private static final int LEFT_SHIFT = 0xA0;
    private static final int RIGHT_SHIFT = 0xA1;
    private static final int LEFT_CTRL = 0xA2;
    private static final int RIGHT_CTRL = 0xA3;
    private static final int LEFT_ALT = 0xA4;
    private static final int RIGHT_ALT = 0xA5;
    private static final int LAST_KEY = 0xFE;
    private static final int READ_OBJECTS = 1;
    private static final Set<Integer> NOT_OTHER = Set.of(0x10, 0x11, 0x12, LEFT_WIN, RIGHT_WIN, LEFT_SHIFT, RIGHT_SHIFT, LEFT_CTRL, RIGHT_CTRL, LEFT_ALT, RIGHT_ALT);

    private boolean anyHeld;
    /** What was typed before the first one went down doesn't count, though Windows still tells of it. */
    private boolean first;

    @Override
    @Nullable
    public Set<Modifier> held() {
        var result = EnumSet.noneOf(Modifier.class);
        if (isDown(LEFT_SHIFT) || isDown(RIGHT_SHIFT)) {
            result.add(Modifier.SHIFT);
        }
        if (isDown(LEFT_WIN) || isDown(RIGHT_WIN)) {
            result.add(Modifier.META);
        }
        var leftCtrl = isDown(LEFT_CTRL);
        var rightCtrl = isDown(RIGHT_CTRL);
        var leftAlt = isDown(LEFT_ALT);
        var rightAlt = isDown(RIGHT_ALT);
        var altGr = leftCtrl && rightAlt && !rightCtrl && !leftAlt; // how Windows reports that key, which is for typing
        if (!altGr) {
            if (leftCtrl || rightCtrl) {
                result.add(Modifier.CTRL);
            }
            if (leftAlt || rightAlt) {
                result.add(Modifier.ALT);
            }
        }
        if (result.isEmpty()) {
            if (anyHeld && (altGr || !seesKeys())) {
                return null;
            }
            anyHeld = false;
        } else if (!anyHeld) {
            anyHeld = true;
            first = true;
        }
        return result;
    }

    /** False while another desktop is shown, such as the lock screen or the one after Ctrl+Alt+Del. */
    private static boolean seesKeys() {
        var user32 = NativeLibrary.getInstance("user32");
        var desktop = (Pointer) user32.getFunction("OpenInputDesktop").invoke(Pointer.class, new Object[] { 0, 0, READ_OBJECTS });
        if (desktop == null) {
            return false;
        }
        user32.getFunction("CloseDesktop").invokeInt(new Object[] { desktop });
        return true;
    }

    @Override
    public boolean otherKey() {
        var counts = first ? 0x8000 : 0x8001; // is down, or also went down since the last call
        first = false;
        var found = false;
        for (var key = 1; key <= LAST_KEY; key++) {
            if (!NOT_OTHER.contains(key) && (User32.INSTANCE.GetAsyncKeyState(key) & counts) != 0) {
                found = true; // and on, as asking is what clears the others
            }
        }
        return found;
    }

    private static boolean isDown(int key) {
        return (User32.INSTANCE.GetAsyncKeyState(key) & 0x8000) != 0;
    }
}
