package com.getpcpanel.rest.model.ws;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** A virtual device's control stands at {@code value} (0–255) now, as what it controls changed; nobody moved it. */
@JsonTypeName("control_position")
public record WsControlPositionEvent(String serial, int index, int value) implements WsEvent {
}
