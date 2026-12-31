package dev.niels.x11;

import java.nio.ByteBuffer;

/**
 * Keys taken from every program, whichever has the focus, until {@link #release}. A combination counts whether or not Caps Lock and
 * Num Lock are on, and a held key gives one release, when it comes up.
 */
public final class X11KeyGrabs {
    public static final int SHIFT = 1;
    public static final int CONTROL = 4;
    public static final int ALT = 8;
    public static final int SUPER = 64;
    private static final int CAPS_LOCK = 2;
    private static final int NUM_LOCK = 16;
    private static final int[] LOCKS = { 0, CAPS_LOCK, NUM_LOCK, CAPS_LOCK | NUM_LOCK };
    private static final int CORE_KEYBOARD = 0x100;

    /** Told on the client's thread, so it answers quickly. A press is repeated while the key is held. */
    public interface Listener {
        void key(boolean pressed, int keycode, int modifiers);
    }

    private final X11Client client;
    private final int firstKeycode;
    private final int perKeycode;
    private final int[] keysyms;

    X11KeyGrabs(X11Client client, int firstKeycode, int lastKeycode, Listener listener) throws X11Exception {
        this.client = client;
        this.firstKeycode = firstKeycode;
        var count = lastKeycode - firstKeycode + 1;
        var mapping = client.ask(X11Client.request(101, 0, 8).put((byte) firstKeycode).put((byte) count), "the keyboard");
        perKeycode = mapping.get(1) & 0xFF;
        keysyms = new int[count * perKeycode];
        for (var i = 0; i < keysyms.length; i++) {
            keysyms[i] = mapping.getInt(32 + i * 4);
        }
        tellOnlyRealReleases();
        client.onEvent(client.root(), event -> {
            var kind = event.get(0) & 0x7F;
            if (kind == X11Client.KEY_PRESS || kind == X11Client.KEY_RELEASE) {
                listener.key(kind == X11Client.KEY_PRESS, event.get(1) & 0xFF, event.getShort(28) & (SHIFT | CONTROL | ALT | SUPER));
            }
        });
    }

    /** Without this a held key also comes up before each repeat. */
    private void tellOnlyRealReleases() throws X11Exception {
        var xkb = client.extension("XKEYBOARD");
        if (xkb != 0) {
            client.ask(X11Client.request(xkb, 0, 8).putShort((short) 1).putShort((short) 0), "the keyboard extension");
            client.ask(X11Client.request(xkb, 21, 28).putShort((short) CORE_KEYBOARD).putShort((short) 0).putInt(1).putInt(1), "how keys repeat");
        }
    }

    /** The key that gives {@code keysym} in the current layout, 0 without one. */
    public int keycode(int keysym) {
        for (var level = 0; level < perKeycode; level++) {
            for (var key = 0; key * perKeycode < keysyms.length; key++) {
                if (keysyms[key * perKeycode + level] == keysym) {
                    return firstKeycode + key;
                }
            }
        }
        return 0;
    }

    /** Takes a combination; false when another program has it. */
    public boolean grab(int keycode, int modifiers) throws X11Exception {
        for (var locks : LOCKS) {
            var request = X11Client.request(33, 1, 16).putInt(client.root()).putShort((short) (modifiers | locks)).put((byte) keycode).put((byte) 1).put((byte) 1);
            if (!client.accepts(request)) {
                release(keycode, modifiers);
                return false;
            }
        }
        return true;
    }

    public void release(int keycode, int modifiers) throws X11Exception {
        for (var locks : LOCKS) {
            ByteBuffer request = X11Client.request(34, keycode, 12).putInt(client.root()).putShort((short) (modifiers | locks));
            client.send(request);
        }
    }
}
