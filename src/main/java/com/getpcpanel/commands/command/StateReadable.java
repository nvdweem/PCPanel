package com.getpcpanel.commands.command;

import javax.annotation.Nullable;

/**
 * A button action whose on/off state can be read back, such as "this profile is active": what a button's light shows.
 * Mute and deafen actions report their state through the {@code MuteStateResolver}s instead.
 */
public interface StateReadable {
    /** Whether the action's state is on for the device {@code serial}, or null when it is unknown. */
    @Nullable
    Boolean readState(String serial);
}
