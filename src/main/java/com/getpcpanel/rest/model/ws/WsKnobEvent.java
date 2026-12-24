package com.getpcpanel.rest.model.ws;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** A control moved to {@code value} (0–255); a control that sends steps also gives the steps it turned ({@code ticks}). */
@JsonTypeName("knob_rotate")
public record WsKnobEvent(String serial, int knob, int value, @Nullable Integer ticks) implements WsEvent {
}
