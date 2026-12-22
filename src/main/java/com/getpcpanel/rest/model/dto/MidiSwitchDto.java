package com.getpcpanel.rest.model.dto;

/** Switches something of a MIDI device on or off: learning controls as they are used, or being connected. */
public record MidiSwitchDto(boolean on) {
}
