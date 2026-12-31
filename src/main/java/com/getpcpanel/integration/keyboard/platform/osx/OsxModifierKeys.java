package com.getpcpanel.integration.keyboard.platform.osx;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.LongSupplier;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.shortcuts.ModifierKeys;
import com.sun.jna.NativeLibrary;

/** Asks macOS for the state of the modifiers and how many keys were pressed, which unlike listening to the keys needs no permission. */
class OsxModifierKeys implements ModifierKeys {
    private static final int SESSION = 0; // kCGEventSourceStateCombinedSessionState
    private static final int SHIFT = 0x20000;
    private static final int CONTROL = 0x40000;
    private static final int OPTION = 0x80000;
    private static final int COMMAND = 0x100000;
    private static final int[] PRESSES = { 10, 1, 3, 25 }; // kCGEventKeyDown, and the mouse's left, right and other buttons

    private final LongSupplier flagsNow;
    private final LongSupplier pressesNow;
    private boolean anyHeld;
    /** As last told, or from before the first modifier went down: a key can go down right along with it. */
    private long presses;

    OsxModifierKeys() {
        this(OsxModifierKeys::flags, OsxModifierKeys::presses);
    }

    OsxModifierKeys(LongSupplier flagsNow, LongSupplier pressesNow) {
        this.flagsNow = flagsNow;
        this.pressesNow = pressesNow;
    }

    @Override
    public Set<Modifier> held() {
        var before = anyHeld ? presses : pressesNow.getAsLong();
        var flags = flagsNow.getAsLong();
        var result = EnumSet.noneOf(Modifier.class);
        if ((flags & SHIFT) != 0) {
            result.add(Modifier.SHIFT);
        }
        if ((flags & CONTROL) != 0) {
            result.add(Modifier.CTRL);
        }
        if ((flags & OPTION) != 0) {
            result.add(Modifier.ALT);
        }
        if ((flags & COMMAND) != 0) {
            result.add(Modifier.META);
        }
        if (result.isEmpty()) {
            presses = before;
        }
        anyHeld = !result.isEmpty();
        return result;
    }

    @Override
    public boolean otherKey() {
        var now = pressesNow.getAsLong();
        var other = now != presses;
        presses = now;
        return other;
    }

    private static long flags() {
        return NativeLibrary.getInstance("CoreGraphics").getFunction("CGEventSourceFlagsState").invokeLong(new Object[] { SESSION });
    }

    private static long presses() {
        var coreGraphics = NativeLibrary.getInstance("CoreGraphics");
        var result = 0L;
        for (var kind : PRESSES) {
            result += Integer.toUnsignedLong(coreGraphics.getFunction("CGEventSourceCounterForEventType").invokeInt(new Object[] { SESSION, kind }));
        }
        return result;
    }
}
