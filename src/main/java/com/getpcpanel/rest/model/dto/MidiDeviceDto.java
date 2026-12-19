package com.getpcpanel.rest.model.dto;

import java.util.List;

import javax.annotation.Nullable;

/**
 * A detected MIDI device for the device-listing UI (MIDI is auto-discovered): {@code problem} says why it did not open,
 * {@code templateId} is the template it runs from (none: its controls are learned), and {@code suggestions} are the
 * templates made for a device of its name.
 */
public record MidiDeviceDto(String id, String name, boolean connected, @Nullable String problem, @Nullable String templateId,
        List<MidiTemplateInfoDto> suggestions) {
}
