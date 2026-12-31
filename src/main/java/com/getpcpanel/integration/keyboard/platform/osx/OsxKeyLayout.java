package com.getpcpanel.integration.keyboard.platform.osx;

import javax.annotation.Nullable;

import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

/**
 * Which key has a letter on it in the keyboard layout in use: a key code is a place on the keyboard, and Z is not in the same place on a
 * German keyboard as on a US one. macOS only answers on the first thread.
 */
final class OsxKeyLayout {
    private static final int LAST_TYPING_KEY = 0x32;
    private static final int DISPLAY = 3; // kUCKeyActionDisplay
    private static final int NO_DEAD_KEYS = 1; // kUCKeyTranslateNoDeadKeysMask

    private OsxKeyLayout() {
    }

    /** The key code of a shortcut's key; negative when there is none. */
    static short keyCode(String key) {
        if (key.length() == 1 && Character.isLetter(key.charAt(0))) {
            // The layout in use, or for one without Latin letters the one macOS takes shortcuts from.
            var source = carbon().getFunction("TISCopyCurrentASCIICapableKeyboardLayoutInputSource").invokePointer(new Object[0]);
            if (source != null) {
                try {
                    var code = keyCode(key.charAt(0), source);
                    if (code >= 0) {
                        return code;
                    }
                } finally {
                    carbon().getFunction("CFRelease").invokeVoid(new Object[] { source });
                }
            }
        }
        return OsxKeyboard.keyCode(key);
    }

    static short keyCode(char letter, Pointer inputSource) {
        var data = property(inputSource, "kTISPropertyUnicodeKeyLayoutData");
        if (data == null) {
            return -1;
        }
        var layout = carbon().getFunction("CFDataGetBytePtr").invokePointer(new Object[] { data });
        var keyboard = carbon().getFunction("LMGetKbdType").invokeInt(new Object[0]) & 0xFF;
        var translate = carbon().getFunction("UCKeyTranslate");
        var deadKeys = new Memory(4);
        var length = new Memory(8);
        var text = new Memory(8);
        for (var code = 0; code <= LAST_TYPING_KEY; code++) {
            deadKeys.setInt(0, 0);
            var error = translate.invokeInt(new Object[] { layout, code, DISPLAY, 0, keyboard, NO_DEAD_KEYS, deadKeys, text.size() / 2, length, text });
            if (error == 0 && length.getLong(0) == 1 && Character.toUpperCase(text.getChar(0)) == Character.toUpperCase(letter)) {
                return (short) code;
            }
        }
        return -1;
    }

    @Nullable
    static Pointer property(Pointer inputSource, String name) {
        var key = carbon().getGlobalVariableAddress(name).getPointer(0);
        return carbon().getFunction("TISGetInputSourceProperty").invokePointer(new Object[] { inputSource, key });
    }

    static NativeLibrary carbon() {
        return NativeLibrary.getInstance("Carbon");
    }
}
