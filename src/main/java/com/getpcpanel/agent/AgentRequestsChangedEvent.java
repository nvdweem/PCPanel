package com.getpcpanel.agent;

import java.util.List;

import com.getpcpanel.agent.dto.AgentRequestDto;

/** What agents wait for the user to agree to changed; {@code requests} is all of it now, oldest first. */
public record AgentRequestsChangedEvent(List<AgentRequestDto> requests) {
}
