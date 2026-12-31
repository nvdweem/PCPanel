package com.getpcpanel.shortcuts;

/** How a shortcut stands with the system. */
public enum ShortcutStatus {
    ACTIVE,
    /** No keys chosen yet, or keys that can't be a shortcut. */
    INCOMPLETE,
    /** Only modifiers, where the desktop takes no shortcut without another key. */
    NEEDS_KEY,
    /** Another shortcut of PCPanel has the same keys. */
    DUPLICATE,
    /** The system or another program has these keys. */
    TAKEN,
    /** The desktop hasn't been asked yet, or the user said no there. */
    NOT_ALLOWED,
    /** The desktop knows the shortcut but gave it no keys. */
    NO_KEY,
    UNAVAILABLE
}
