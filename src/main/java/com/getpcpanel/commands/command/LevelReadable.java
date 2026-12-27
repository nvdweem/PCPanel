package com.getpcpanel.commands.command;

import javax.annotation.Nullable;

/** A dial action whose target's current level can be read back, in the same 0..1 domain the action sets. */
public interface LevelReadable {
    /** The target's level right now, or null when it is unknown (target not running, not resolvable). */
    @Nullable
    Float readLevel();

    /** Whether setting the level also unmutes the target. */
    default boolean unmutesOnChange() {
        return false;
    }

    /**
     * What {@link #readLevel()} reads now, when that can change while the control stays put (the focused app); null
     * for a fixed target. Another value is another target, which "no volume jumps" treats as changed elsewhere.
     */
    @Nullable
    default Object levelTarget() {
        return null;
    }

    /** The level for the action on control {@code control} of device {@code serial}, for an action whose target depends on its control. */
    @Nullable
    default Float readLevel(String serial, int control) {
        return readLevel();
    }

    /** {@link #levelTarget()} for the action on control {@code control} of device {@code serial}. */
    @Nullable
    default Object levelTarget(String serial, int control) {
        return levelTarget();
    }
}
