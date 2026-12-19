package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** A detected MIDI input device for the device-listing UI (MIDI is auto-discovered); {@code problem} says why it did not open. */
public record MidiDeviceDto(String id, String name, boolean connected, @Nullable String problem) {
}
