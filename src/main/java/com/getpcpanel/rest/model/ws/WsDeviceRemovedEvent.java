package com.getpcpanel.rest.model.ws;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** A saved device was removed: the UI drops it from its list. */
@JsonTypeName("device_removed")
public record WsDeviceRemovedEvent(String serial) implements WsEvent {
}
