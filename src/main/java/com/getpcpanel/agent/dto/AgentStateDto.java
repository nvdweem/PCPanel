package com.getpcpanel.agent.dto;

import java.time.Instant;
import java.util.List;

import javax.annotation.Nullable;


/**
 * The switch for agents, the address they connect to, whether there is a key and which agents were let in. {@code key} is
 * only there in the answer to making one: it isn't stored.
 */
public record AgentStateDto(boolean enabled, String address, boolean hasKey, @Nullable String key, List<String> agents, @Nullable Instant lastUsed) {
}
