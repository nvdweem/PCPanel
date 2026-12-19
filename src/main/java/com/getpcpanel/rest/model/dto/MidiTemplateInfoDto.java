package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** A MIDI template in a list; {@code builtIn} is false for the user's own. */
public record MidiTemplateInfoDto(String id, String name, @Nullable String author, boolean builtIn) {
}
