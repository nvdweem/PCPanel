package com.getpcpanel.agent;

import com.getpcpanel.agent.AgentAccess.Agent;

import io.quarkus.vertx.http.runtime.CurrentVertxRequest;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Which agent a tool runs for: the one whose access token its request carried, as the filter in front of the MCP server found it. */
@ApplicationScoped
public class AgentDoor {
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

    private Agent current() {
        var request = current.getCurrent();
        Agent agent = request == null ? null : request.get(AGENT);
        if (agent == null) {
            throw new AgentException("The user does not let you configure PCPanel");
        }
        return agent;
    }
}
