package com.getpcpanel.commands.command;

import javax.annotation.Nullable;

/** An action that names what it acts on, for a display that shows its control: who is selected, for instance. */
public interface DisplayText {
    /** The text for the action on control {@code control} of device {@code serial}; null leaves it to the action's label. */
    @Nullable
    String displayText(String serial, int control);
}
