package com.getpcpanel.rest.model.ws;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.profile.dto.OutputSetting;

/** What a display or light shows in a profile changed; null when it is back to its default. */
@JsonTypeName("output_changed")
public record WsOutputChangedEvent(String serial, String profile, int index, @Nullable OutputSetting output) implements WsEvent {
}
