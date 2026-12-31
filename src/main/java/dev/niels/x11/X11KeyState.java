package dev.niels.x11;

import java.util.BitSet;

/** What the keyboard and the mouse buttons are doing, whichever window has the focus. */
public final class X11KeyState {
    private static final int BUTTONS = 0x0700; // the left, middle and right one, not the wheel

    private final X11Client client;
    private final BitSet modifierKeys = new BitSet(256);

    X11KeyState(X11Client client) throws X11Exception {
        this.client = client;
        var mapping = client.ask(X11Client.request(119, 0, 4), "the modifier keys");
        for (var i = 0; i < 8 * (mapping.get(1) & 0xFF); i++) {
            modifierKeys.set(mapping.get(32 + i) & 0xFF);
        }
    }

    /** The modifiers held, as in {@link X11KeyGrabs}. */
    public int modifiers() throws X11Exception {
        return pointer() & (X11KeyGrabs.SHIFT | X11KeyGrabs.CONTROL | X11KeyGrabs.ALT | X11KeyGrabs.SUPER);
    }

    /** Whether a key that is no modifier, or a mouse button, is down. */
    public boolean otherDown() throws X11Exception {
        if ((pointer() & BUTTONS) != 0) {
            return true;
        }
        var keymap = client.ask(X11Client.request(44, 0, 4), "the keys that are down");
        var down = new byte[32];
        keymap.get(8, down);
        var keys = BitSet.valueOf(down);
        keys.andNot(modifierKeys);
        return !keys.isEmpty();
    }

    private int pointer() throws X11Exception {
        return client.ask(X11Client.request(38, 0, 8).putInt(client.root()), "the modifiers").getShort(24) & 0xFFFF;
    }
}
