package com.getpcpanel.rest.model.ws;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.device.feedback.ShownText;

/**
 * What a device's outputs show now: its level outputs (LED rings, motor faders) by output index, 0–255, its lit lights by
 * output index, {@code on} or {@code blink}, and what its displays show by output index.
 */
@JsonTypeName("output_levels")
public record WsOutputLevelsEvent(String serial, Map<Integer, Integer> levels, Map<Integer, String> lights, Map<Integer, ShownText> texts) implements WsEvent {
}
