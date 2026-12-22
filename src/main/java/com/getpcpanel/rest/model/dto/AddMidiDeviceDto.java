package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** Adds a MIDI device: the template it runs (a new, empty one when null). */
public record AddMidiDeviceDto(@Nullable String templateId) {
}
