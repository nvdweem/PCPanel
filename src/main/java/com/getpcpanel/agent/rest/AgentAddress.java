package com.getpcpanel.agent.rest;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import jakarta.enterprise.context.ApplicationScoped;

/** Where agents find PCPanel: always by {@code localhost}, which its login and the tokens it gives belong to. */
@ApplicationScoped
public class AgentAddress {
    @ConfigProperty(name = "quarkus.http.port", defaultValue = "7654") int port;

    public String base() {
        return "http://localhost:" + port;
    }

    public String mcp() {
        return base() + "/mcp";
    }
}
