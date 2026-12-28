package com.getpcpanel.rest.model.dto;

import java.util.Map;

import javax.annotation.Nullable;

/**
 * A MIDI device as added: the template it runs (null until a save from before templates is given one), whether it was let
 * go of, and for each of its meters that light one LED at a time whether it shows one light instead of a bar, by control id.
 */
public record MidiDeviceStatusDto(@Nullable String templateId, boolean disconnected, Map<String, Boolean> oneLight) {
}
