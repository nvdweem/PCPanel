package com.getpcpanel.agent.dto;

import java.time.Instant;
import java.util.List;

import javax.annotation.Nullable;

/** The switch for agents, the address they connect to and the agents the user let in. */
public record AgentStateDto(boolean enabled, String address, List<AgentDto> agents) {
    /** An agent that was let in; {@code runActions} when it may run actions right away, {@code lastUsed} is since the app started. */
    public record AgentDto(String id, String name, Instant since, boolean runActions, @Nullable Instant lastUsed) {
    }
}
