package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** A MIDI device as added: the template it runs (null until a save from before templates is given one), and whether it was let go of. */
public record MidiDeviceStatusDto(@Nullable String templateId, boolean disconnected) {
}
