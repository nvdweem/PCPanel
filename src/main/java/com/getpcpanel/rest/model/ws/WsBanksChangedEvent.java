package com.getpcpanel.rest.model.ws;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.profile.dto.ControlBanks;

/** A control's banks in a profile changed; null when it has none now. */
@JsonTypeName("banks_changed")
public record WsBanksChangedEvent(String serial, String profile, int index, @Nullable ControlBanks banks) implements WsEvent {
}
