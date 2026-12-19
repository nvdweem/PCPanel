package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** The template a MIDI device runs from; null learns its controls instead. */
public record SetMidiTemplateDto(@Nullable String templateId) {
}
