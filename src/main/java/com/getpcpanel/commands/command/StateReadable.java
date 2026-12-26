package com.getpcpanel.commands.command;

import javax.annotation.Nullable;

/**
 * A button action whose on/off state can be read back, such as "this profile is active": what a button's light shows.
 * Mute and deafen actions report their state through the {@code MuteStateResolver}s instead.
 */
public interface StateReadable {
    /** Whether the action, on control {@code control} of device {@code serial}, is on; null when that is unknown. */
    @Nullable
    Boolean readState(String serial, int control);

    /** What the state comes from when that is not plain from the action, such as a Home Assistant entity; for the UI to name. */
    @Nullable
    default String stateSource() {
        return null;
    }
}
