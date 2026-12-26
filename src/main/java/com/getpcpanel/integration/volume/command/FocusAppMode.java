package com.getpcpanel.integration.volume.command;

/** What {@link CommandVolumeFocusToDial} does with the app. */
public enum FocusAppMode {
    /** The dial controls that app instead. */
    replace,
    /** Adds the app to the dial's apps, or takes it off when it is one of them. */
    toggle,
    add,
    remove
}
