package com.getpcpanel.agent.rest;

import java.util.List;

import com.getpcpanel.agent.AgentAccess;
import com.getpcpanel.agent.AgentApps;
import com.getpcpanel.agent.AgentException;
import com.getpcpanel.agent.AgentOAuth;
import com.getpcpanel.agent.AgentRequests;
import com.getpcpanel.agent.dto.AgentAppDto;
import com.getpcpanel.agent.dto.AgentRequestDto;
import com.getpcpanel.agent.dto.AgentStateDto;
import com.getpcpanel.agent.dto.AgentStateDto.AgentDto;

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
 * {@code /api}, which an agent's token does not open, so an agent can't agree to its own requests.
 */
@Path("/api/agents")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class AgentResource {
    @Inject AgentAccess access;
    @Inject AgentRequests requests;
    @Inject AgentOAuth oauth;
    @Inject AgentApps apps;
    @Inject AgentAddress address;

    public record Switch(boolean enabled) {
    }

    /** Whether an agent may run actions right away, and see what values are now. */
    public record Permissions(boolean runActions, boolean readValues) {
    }

    /** How something the user asked for went: {@code done}, {@code refused}, or {@code failed} with a message. */
    public record Result(String state, String message) {
    }

    @GET
    public AgentStateDto state() {
        return new AgentStateDto(access.enabled(), address.mcp(),
                access.agents().stream().map(a -> new AgentDto(a.id(), a.name(), a.since(), a.runActions(), a.readValues(), access.lastUsed(a.id()))).toList());
    }

    @PUT
    public AgentStateDto setEnabled(Switch request) {
        access.setEnabled(request.enabled());
        if (!request.enabled()) {
            requests.drop(null);
            requests.askAgain(null);
            oauth.stop();
        }
        return state();
    }

    @PUT
    @Path("/connected/{id}")
    public AgentStateDto setPermissions(@PathParam("id") String id, Permissions permissions) {
        access.setPermissions(id, permissions.runActions(), permissions.readValues());
        requests.askAgain(id);
        return state();
    }

    @DELETE
    @Path("/connected/{id}")
    public AgentStateDto remove(@PathParam("id") String id) {
        var removed = access.remove(id);
        requests.askAgain(id);
        if (removed != null) {
            requests.drop(removed.name());
        }
        return state();
    }

    @GET
    @Path("/apps")
    public List<AgentAppDto> apps() {
        return apps.list(address.mcp());
    }

    /** Puts PCPanel in the configuration of a known agent. */
    @POST
    @Path("/apps/{id}")
    public Result connectApp(@PathParam("id") String id) {
        return result(() -> apps.connect(id, address.mcp()));
    }

    @DELETE
    @Path("/apps/{id}")
    public Result disconnectApp(@PathParam("id") String id) {
        return result(() -> apps.disconnect(id));
    }

    @GET
    @Path("/requests")
    public List<AgentRequestDto> requests() {
        return requests.waiting();
    }

    @POST
    @Path("/requests/{id}")
    public Result answer(@PathParam("id") String id, AgentRequests.Answer answer) {
        var outcome = requests.answer(id, answer);
        if (outcome == null) {
            throw new NotFoundException("This request was answered or dropped already");
        }
        return new Result(outcome.state(), outcome.message());
    }

    private static Result result(Runnable work) {
        try {
            work.run();
            return new Result("done", "");
        } catch (AgentException e) {
            return new Result("failed", e.getMessage());
        }
    }
}
