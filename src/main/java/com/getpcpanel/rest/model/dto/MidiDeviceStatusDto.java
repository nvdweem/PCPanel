package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** A MIDI device as added: the template it runs (null for one that learns without one), whether it learns, and whether it was let go of. */
public record MidiDeviceStatusDto(@Nullable String templateId, boolean learning, boolean disconnected) {
}
