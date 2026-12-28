package com.getpcpanel.rest.model.dto;

/** Switches something of a MIDI device on or off: being connected, a meter showing one light. */
public record MidiSwitchDto(boolean on) {
}
