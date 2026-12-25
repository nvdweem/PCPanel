package com.getpcpanel.agent.rest;

import java.util.List;

import javax.annotation.Nullable;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.getpcpanel.agent.AgentAccess;
import com.getpcpanel.agent.AgentRequests;
import com.getpcpanel.agent.dto.AgentRequestDto;
import com.getpcpanel.agent.dto.AgentStateDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/**
 * The user's side of agents (Settings &gt; Agents, and the question whether to agree to what one asks). Under
 * {@code /api}, which an agent's key does not open, so an agent can't agree to its own requests.
 */
@Path("/api/agents")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class AgentResource {
    @Inject AgentAccess access;
    @Inject AgentRequests requests;
    @ConfigProperty(name = "quarkus.http.port", defaultValue = "7654") int port;

    public record Switch(boolean enabled) {
    }

    public record Answer(boolean allow) {
    }

    /** How the user's answer went: {@code done}, {@code refused}, or {@code failed} with a message. */
    public record Result(String state, String message) {
    }

    @GET
    public AgentStateDto state() {
        return state(null);
    }

    @PUT
    public AgentStateDto setEnabled(Switch request) {
        access.setEnabled(request.enabled());
        if (!request.enabled()) {
            requests.drop(null);
        }
        return state(null);
    }

    /** Makes a new key, replacing the old one and letting out the agents that used it. */
    @POST
    @Path("/key")
    public AgentStateDto newKey() {
        requests.drop(null);
        return state(access.newKey());
    }

    @DELETE
    @Path("/key")
    public AgentStateDto revokeKey() {
        access.revokeKey();
        requests.drop(null);
        return state(null);
    }

    @DELETE
    @Path("/connected/{name}")
    public AgentStateDto remove(@PathParam("name") String name) {
        access.remove(name);
        requests.drop(name);
        return state(null);
    }

    @GET
    @Path("/requests")
    public List<AgentRequestDto> requests() {
        return requests.waiting();
    }

    @POST
    @Path("/requests/{id}")
    public Result answer(@PathParam("id") String id, Answer answer) {
        var outcome = requests.answer(id, answer.allow());
        if (outcome == null) {
            throw new NotFoundException("This request was answered or dropped already");
        }
        return new Result(outcome.state(), outcome.message());
    }

    private AgentStateDto state(@Nullable String key) {
        return new AgentStateDto(access.enabled(), "http://localhost:" + port + "/mcp", access.hasKey(), key, access.agents(), access.lastUsed());
    }
}
