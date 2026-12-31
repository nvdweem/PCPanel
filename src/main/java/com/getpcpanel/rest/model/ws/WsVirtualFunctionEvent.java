package com.getpcpanel.rest.model.ws;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** A virtual device is in another function now: {@code normal} or the id of the button that switches to it. */
@JsonTypeName("virtual_function")
public record WsVirtualFunctionEvent(String serial, String function) implements WsEvent {
}
