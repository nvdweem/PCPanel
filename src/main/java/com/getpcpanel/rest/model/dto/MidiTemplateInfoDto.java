package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** A MIDI template in a list; {@code builtIn} is false for the user's own; {@code forScreen} is one that comes with the app for a virtual device, without any MIDI messages. */
public record MidiTemplateInfoDto(String id, String name, @Nullable String author, boolean builtIn, boolean forScreen) {
}
