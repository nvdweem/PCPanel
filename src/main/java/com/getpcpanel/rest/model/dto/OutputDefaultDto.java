package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

import com.getpcpanel.commands.command.Command;

/**
 * What decides an output of a control while its own field is empty.
 *
 * @param output  the output this is about
 * @param by      what decides it
 * @param action  the action that does, or that is named next to the bank
 * @param follows what that action's state comes from, such as a Home Assistant entity
 * @param now     what that gives now: on or off, a level such as 40%, or a text; null while it is unknown
 */
public record OutputDefaultDto(Output output, By by, @Nullable Command action, @Nullable String follows, @Nullable String now) {
    public enum Output {light, level, text}

    public enum By {
        /** The state, level or name of an action. */
        action,
        /** Whether the button is held. */
        pressed,
        /** The name of the active bank. */
        bank,
        /** The name of the control the display belongs with. */
        name,
        time,
        /** What the base layer has set for this output. */
        baseLayer,
        nothing
    }
}
