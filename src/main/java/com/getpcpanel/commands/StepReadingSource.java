package com.getpcpanel.commands;

import javax.annotation.Nullable;

/**
 * Where an action on a control that sends steps reads the current value of what it sets (an MQTT topic, an OSC
 * address, a Home Assistant entity), so a step goes on from there. Each integration that has such actions offers one.
 */
public interface StepReadingSource {
    /** The start of the reading keys this source answers, such as {@code mqtt:}. */
    String prefix();

    /** The value last received for {@code what} (the key after the prefix), or null when nothing has come in; starts listening. */
    @Nullable
    Double latest(String what);

    /** The current value for a step: {@link #latest} for a source that is told of changes, a fresh read for one that is asked. */
    @Nullable
    default Double read(String what) {
        return latest(what);
    }
}
