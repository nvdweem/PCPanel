package com.getpcpanel.device;

import javax.annotation.Nullable;

/**
 * Devices without hardware, which are used with the mouse. They are recognized by their id alone, so also one that is no
 * longer in the save (after an undo) is known as one.
 */
public final class VirtualDevices {
    /** A virtual device's place among the MIDI ports; its device id is {@code midi:virtual:<uuid>}. */
    public static final String PORT_PREFIX = "virtual:";
    public static final String ID_PREFIX = "midi:" + PORT_PREFIX;

    private VirtualDevices() {
    }

    public static boolean isVirtual(@Nullable String serial) {
        return serial != null && serial.startsWith(ID_PREFIX);
    }
}
