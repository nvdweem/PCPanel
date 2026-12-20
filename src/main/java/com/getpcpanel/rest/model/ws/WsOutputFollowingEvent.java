package com.getpcpanel.rest.model.ws;

import java.util.Set;

import com.fasterxml.jackson.annotation.JsonTypeName;

/** Which outputs of a device follow something (see {@code FollowingOutputsChangedEvent}), by output index. */
@JsonTypeName("output_following")
public record WsOutputFollowingEvent(String serial, Set<Integer> outputs) implements WsEvent {
}
