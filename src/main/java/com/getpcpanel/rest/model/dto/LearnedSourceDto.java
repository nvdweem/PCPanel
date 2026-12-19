package com.getpcpanel.rest.model.dto;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One control a device sent from while learning: its source ({@code cc:0:7}), the kind of control it most likely is, the
 * input binding for it, its last value and how many messages it sent.
 */
@RegisterForReflection
public record LearnedSourceDto(String key, String kind, InputBinding binding, int lastValue, int count) {
}
