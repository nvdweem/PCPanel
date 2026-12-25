package com.getpcpanel.agent.dto;

/** A known agent: its configuration file, how to log in from it, whether it is on this computer and has PCPanel's address. */
public record AgentAppDto(String id, String name, String file, String signIn, boolean found, boolean connected) {
}
