package com.getpcpanel.rest.model.ws;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** The notifications showing now and those waiting under one that shows, by id. */
@JsonTypeName("alerts_lit")
public record WsAlertsLitEvent(List<String> showing, List<String> waiting) implements WsEvent {
}
