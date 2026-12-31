package com.getpcpanel.device.provider.midi.virtual;

/** The controls of a virtual device are those of {@code function} now: {@code normal} or the id of the button that switches to it. */
public record VirtualFunctionEvent(String serial, String function) {
}
