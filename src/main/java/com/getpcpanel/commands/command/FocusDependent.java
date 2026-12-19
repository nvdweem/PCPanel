package com.getpcpanel.commands.command;

/**
 * An action whose target is the focused application. Finding that application can start a process (Linux), so code that
 * reads such actions repeatedly reads them when the focus changes instead.
 */
public interface FocusDependent {
}
