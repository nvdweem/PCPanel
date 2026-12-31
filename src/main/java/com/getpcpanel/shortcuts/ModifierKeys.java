package com.getpcpanel.shortcuts;

import java.util.Set;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;

/**
 * Tells what Ctrl, Shift, Alt and Win are doing, whichever program is in front. No system reports a combination of only those as a
 * shortcut, so {@link ModifierShortcuts} looks at them itself. Used by one thread.
 */
public interface ModifierKeys extends AutoCloseable {
    /** The ones held now; null while the system doesn't tell. */
    @Nullable
    Set<Modifier> held();

    /** Whether any other key or a mouse button is down, or went down since the last call or since {@link #held} last gave none. Never which one. */
    boolean otherKey();

    @Override
    default void close() {
    }
}
