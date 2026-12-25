package com.getpcpanel.rest.model.ws;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** Whether each integration that holds a connection has one now, by its settings tab's name. */
@JsonTypeName("integration_status")
public record WsIntegrationStatusEvent(Map<String, Boolean> connected) implements WsEvent {
}
