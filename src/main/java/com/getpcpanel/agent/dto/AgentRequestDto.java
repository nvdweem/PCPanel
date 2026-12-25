package com.getpcpanel.agent.dto;

import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Something an agent waits for the user to agree to: letting it in ({@code connect}) or a change with actions that run
 * things on this PC ({@code change}) or running such an action right away ({@code run}), whose {@code details} name each of those in full.
 */
@RegisterForReflection(targets = { AgentRequestDto.class, AgentRequestDto[].class, AgentRequestDto.Kind.class })
public record AgentRequestDto(String id, Kind kind, String agent, String summary, List<String> details) {
    public enum Kind {
        connect, change, run
    }
}
