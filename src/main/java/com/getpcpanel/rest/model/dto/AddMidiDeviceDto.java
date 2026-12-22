package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** Adds a MIDI device: the template it runs (a new, empty one when null), and whether it learns controls as they are used. */
public record AddMidiDeviceDto(@Nullable String templateId, boolean learn) {
}
