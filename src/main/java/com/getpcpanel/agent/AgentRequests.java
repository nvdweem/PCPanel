package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import javax.annotation.Nullable;

import com.getpcpanel.agent.dto.AgentRequestDto;
import com.getpcpanel.agent.dto.AgentRequestDto.Kind;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * What agents wait for the user to agree to in the app: letting a new agent in, and changes with actions that run things
 * on this PC. Kept in memory only, so nothing waits across a restart. Nothing here is reachable for an agent except
 * asking and reading how its own request went.
 */
@Log4j2
@ApplicationScoped
public class AgentRequests {
    /** More than anyone reads; an agent asking beyond it is told to wait. */
    static final int MAX_WAITING = 20;
    private static final int OUTCOMES = 100;
    /** A refused agent that keeps trying doesn't raise the question again for this long. */
    static final long REFUSED_MS = 60_000;

    /** How a change the user had to agree to went. */
    public record Outcome(String agent, String state, String message) {
    }

    /** Makes the change once the user agreed; throws an {@link AgentException} when it no longer can. */
    @FunctionalInterface
    public interface Change {
        String apply();
    }

    private record Waiting(AgentRequestDto request, @Nullable Change change, @Nullable CompletableFuture<Boolean> letIn) {
    }

    private final AgentAccess access;
    private final Event<AgentRequestsChangedEvent> changed;
    private final Map<String, Waiting> waiting = new LinkedHashMap<>();
    private final Map<String, Long> refused = new LinkedHashMap<>();
    private final Map<String, Outcome> outcomes = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Outcome> eldest) {
            return size() > OUTCOMES;
        }
    };

    @Inject
    public AgentRequests(AgentAccess access, Event<AgentRequestsChangedEvent> changed) {
        this.access = access;
        this.changed = changed;
    }

    public synchronized List<AgentRequestDto> waiting() {
        return waiting.values().stream().map(Waiting::request).toList();
    }

    /** Asks the user to let {@code agent} in; completes with the answer. Asking again joins the question already open. */
    public CompletableFuture<Boolean> letIn(String agent) {
        CompletableFuture<Boolean> answer;
        synchronized (this) {
            if (access.isLetIn(agent)) {
                return CompletableFuture.completedFuture(true);
            }
            var refusedAt = refused.get(agent);
            if (refusedAt != null && System.currentTimeMillis() - refusedAt < REFUSED_MS) {
                return CompletableFuture.completedFuture(false);
            }
            for (var w : waiting.values()) {
                if (w.letIn() != null && w.request().agent().equals(agent)) {
                    return w.letIn().copy();
                }
            }
            if (waiting.size() >= MAX_WAITING) {
                return CompletableFuture.completedFuture(false);
            }
            answer = new CompletableFuture<>();
            var request = new AgentRequestDto(UUID.randomUUID().toString(), Kind.connect, agent, agent + " wants to configure PCPanel", List.of());
            waiting.put(request.id(), new Waiting(request, null, answer));
            log.info("Agent '{}' asks to be let in", agent);
        }
        announce();
        return answer.copy();
    }

    /** Holds {@code change} until the user agrees; answers the id to ask {@link #outcome} with. */
    public String hold(String agent, String summary, List<String> details, Change change) {
        var request = new AgentRequestDto(UUID.randomUUID().toString(), Kind.change, agent, summary, List.copyOf(details));
        synchronized (this) {
            if (waiting.size() >= MAX_WAITING) {
                throw new AgentException("The user already has " + MAX_WAITING + " requests to answer in PCPanel; wait until they have");
            }
            waiting.put(request.id(), new Waiting(request, change, null));
        }
        log.info("Agent '{}' asks for a change that runs things: {}", agent, summary);
        announce();
        return request.id();
    }

    /** The user's answer to request {@code id}; the text says what happened. Null when there is no such request (any more). */
    @Nullable
    public Outcome answer(String id, boolean allow) {
        Waiting request;
        synchronized (this) {
            request = waiting.remove(id);
            if (request == null) {
                return null;
            }
        }
        var agent = request.request().agent();
        Outcome outcome;
        if (request.letIn() != null) {
            if (allow) {
                access.letIn(agent);
            } else {
                synchronized (this) {
                    refused.put(agent, System.currentTimeMillis());
                }
            }
            request.letIn().complete(allow);
            outcome = new Outcome(agent, allow ? "done" : "refused", "");
        } else {
            outcome = allow ? apply(request) : new Outcome(agent, "refused", "The user did not agree to this change");
        }
        synchronized (this) {
            outcomes.put(id, outcome);
        }
        announce();
        return outcome;
    }

    private static Outcome apply(Waiting request) {
        var agent = request.request().agent();
        try {
            return new Outcome(agent, "done", request.change().apply());
        } catch (AgentException e) {
            return new Outcome(agent, "failed", e.getMessage());
        } catch (RuntimeException e) {
            log.error("Unable to make a change an agent asked for", e);
            return new Outcome(agent, "failed", "PCPanel could not make this change");
        }
    }

    /** How {@code agent}'s request went: waiting, done, refused or failed; null when it has no such request. */
    @Nullable
    public synchronized Outcome outcome(String agent, String id) {
        var request = waiting.get(id);
        var outcome = request == null ? outcomes.get(id) : new Outcome(request.request().agent(), "waiting", "The user has not answered yet in PCPanel");
        return outcome == null || !outcome.agent().equals(agent) ? null : outcome;
    }

    /**
     * Drops what is waiting, for when agents are switched off or lose their key; {@code agent} null is all of them. An
     * agent that was refused may ask again after it.
     */
    public void drop(@Nullable String agent) {
        var dropped = new ArrayList<Waiting>();
        synchronized (this) {
            refused.keySet().removeIf(name -> agent == null || agent.equals(name));
            waiting.values().removeIf(w -> (agent == null || agent.equals(w.request().agent())) && dropped.add(w));
        }
        dropped.stream().filter(w -> w.letIn() != null).forEach(w -> w.letIn().complete(false));
        if (!dropped.isEmpty()) {
            announce();
        }
    }

    private void announce() {
        changed.fire(new AgentRequestsChangedEvent(waiting()));
    }
}
