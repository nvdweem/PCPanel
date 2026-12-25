package com.getpcpanel.rest.model.ws;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.agent.dto.AgentRequestDto;

/** Everything agents wait for the user to agree to now, oldest first. */
@JsonTypeName("agent_requests")
public record WsAgentRequestsEvent(List<AgentRequestDto> requests) implements WsEvent {
}
