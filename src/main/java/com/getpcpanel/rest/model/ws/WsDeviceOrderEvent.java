package com.getpcpanel.rest.model.ws;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** The order the user gave the devices, by serial; a device it doesn't name comes after those it does. */
@JsonTypeName("device_order")
public record WsDeviceOrderEvent(List<String> serials) implements WsEvent {
}
