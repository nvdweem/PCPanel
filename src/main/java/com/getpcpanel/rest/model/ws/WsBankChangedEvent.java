package com.getpcpanel.rest.model.ws;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** The bank a device's current profile runs now; null when the profile has no banks. */
@JsonTypeName("bank_changed")
public record WsBankChangedEvent(String serial, @Nullable String activeBank) implements WsEvent {
}
