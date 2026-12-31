package com.getpcpanel.shortcuts;

/** The keys of a global shortcut went down or came up; {@code serial} is the device its actions are for, blank without one. */
public record ShortcutPressEvent(String serial, boolean pressed) {
}
