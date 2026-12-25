package com.getpcpanel.rest.model.ws;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** Settings changed other than from the UI (an agent changed the curve library), so what the UI loaded is out of date. */
@JsonTypeName("settings_changed")
public record WsSettingsChangedEvent() implements WsEvent {
}
