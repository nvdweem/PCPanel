package com.getpcpanel.shortcuts;

import java.util.List;

import javax.annotation.Nullable;

/** The system's side of global shortcuts: it has the keys reported to PCPanel whichever program is in front. One bean per build OS. */
public interface ShortcutKeys extends AutoCloseable {
    /** @param name what the shortcut does, for a desktop that shows it to the user */
    record Wanted(String id, KeyCombo combo, String name) {
    }

    /** @param keys the keys as the desktop tells them, when it is the desktop that decides about them */
    record State(ShortcutStatus status, @Nullable String keys) {
        public static final State ACTIVE = new State(ShortcutStatus.ACTIVE, null);
        public static final State TAKEN = new State(ShortcutStatus.TAKEN, null);
        public static final State UNAVAILABLE = new State(ShortcutStatus.UNAVAILABLE, null);
    }

    /** Called from a thread of the system's side. A press may be repeated while the keys are held. */
    interface Listener {
        void pressed(String id);

        void released(String id);
    }

    /** Makes these the shortcuts, in place of the ones before. Returns at once; {@link #state} tells how it went. */
    void apply(List<Wanted> wanted, Listener listener);

    State state(String id);

    /** Gives the keys free for a while, so they can be recorded. */
    default void pause(boolean paused) {
    }

    /** What sees Ctrl, Shift, Alt and Win by themselves, for a shortcut of only those, which never comes to {@link #apply}; null where nothing does. */
    @Nullable
    default ModifierKeys modifierKeys() {
        return null;
    }

    /** The name of the desktop that has to be asked, through {@link #ask}, before shortcuts work; null where none has. */
    @Nullable
    default String desktop() {
        return null;
    }

    /** Has the desktop ask the user about the shortcuts. */
    default void ask() {
    }

    /** Why shortcuts can't work here; null when they can. */
    @Nullable
    default String unavailable() {
        return null;
    }

    @Override
    void close();
}
