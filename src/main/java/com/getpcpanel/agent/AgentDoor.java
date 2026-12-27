package com.getpcpanel.agent;

import javax.annotation.Nullable;

import com.getpcpanel.agent.AgentAccess.Agent;

import io.quarkus.vertx.http.runtime.CurrentVertxRequest;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Which agent a tool runs for: the one whose access token its request carried, as the filter in front of the MCP server found it. */
@ApplicationScoped
public class AgentDoor {
    static final String NO_VALUES = "The user does not let you read values. They can switch it on for you in PCPanel, at Settings > Agents (MCP)";
    private static final String AGENT = AgentDoor.class.getName();

    @Inject CurrentVertxRequest current;

    /** Notes on {@code request} that {@code agent} sent it. */
    public static void passed(RoutingContext request, Agent agent) {
        request.put(AGENT, agent);
    }

    /** The name of the agent behind the current request. */
    public String agent() {
        return current().name();
    }

    /** What tells that agent from another one of the same name. */
    public String agentId() {
        return current().id();
    }

    /** Refuses unless the user lets the agent run actions right away. */
    public void mustRunActions() {
        if (!current().runActions()) {
            throw new AgentException("The user does not let you run actions. They can switch it on for you in PCPanel, at Settings > Agents (MCP)");
        }
    }

    /** Whether the agent gets to see what values are now; no for a change made later, once the user agreed to it. */
    public boolean readsValues() {
        var agent = found();
        return agent != null && agent.readValues();
    }

    /** Refuses unless the user lets the agent see what values are now. */
    public void mustReadValues(String instead) {
        if (!current().readValues()) {
            throw new AgentException(NO_VALUES + ". " + instead);
        }
    }

    @Nullable
    private Agent found() {
        var request = current.getCurrent();
        return request == null ? null : request.get(AGENT);
    }

    private Agent current() {
        var agent = found();
        if (agent == null) {
            throw new AgentException("The user does not let you configure PCPanel");
        }
        return agent;
    }
}
