package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** The template a MIDI device runs from; null gives it a new, empty one. */
public record SetMidiTemplateDto(@Nullable String templateId) {
}
