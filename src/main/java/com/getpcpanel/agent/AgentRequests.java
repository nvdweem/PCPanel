package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.getpcpanel.agent.dto.AgentRequestDto;
import com.getpcpanel.agent.dto.AgentRequestDto.Kind;
import com.getpcpanel.profile.setup.RunsThings;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.JsonNode;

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
    private static final String WAITING = "waiting";
    private static final String RUNNING = "running";

    /** How a change the user had to agree to went. */
    public record Outcome(@Nullable String agentId, String state, String message) {
    }

    /** Makes the change once the user agreed; throws an {@link AgentException} when it no longer can. */
    @FunctionalInterface
    public interface Change {
        String apply();
    }

    /**
     * The user's answer; {@code runActions} and {@code readValues} go with letting an agent in, for what it may do besides
     * changing the setup, and {@code again} with running something: the agent may then do exactly this again until PCPanel closes.
     */
    public record Answer(boolean allow, boolean runActions, boolean readValues, boolean again) {
        static final Answer NO = new Answer(false, false, false, false);
    }

    /**
     * What the user lets an agent do again without asking: the same thing, running the same. {@code content} is everything
     * that decides what happens (the actions whole, the device and so on), compared whatever the order of its fields.
     */
    private record Grant(String agentId, String summary, List<String> details, JsonNode content) {
    }

    /** A question to the user; {@code agentId} is null for an agent that asks to be let in. */
    private record Waiting(AgentRequestDto request, @Nullable String agentId, @Nullable Change change, @Nullable Consumer<Answer> connect,
            @Nullable Grant again) {
    }

    private final Event<AgentRequestsChangedEvent> changed;
    private final Map<String, Waiting> waiting = new LinkedHashMap<>();
    private final Set<Grant> granted = new HashSet<>();
    private final Map<String, Outcome> outcomes = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Outcome> eldest) {
            return size() > OUTCOMES;
        }
    };

    @Inject
    public AgentRequests(Event<AgentRequestsChangedEvent> changed) {
        this.changed = changed;
    }

    public synchronized List<AgentRequestDto> waiting() {
        return waiting.values().stream().map(Waiting::request).toList();
    }

    /** Asks the user to let {@code agent} in; {@code answered} gets the answer, or no when the question is dropped. */
    public String connect(String agent, Consumer<Answer> answered) {
        var request = new AgentRequestDto(UUID.randomUUID().toString(), Kind.connect, agent, agent + " wants to configure PCPanel", List.of());
        add(new Waiting(request, null, null, answered, null));
        log.info("Agent '{}' asks to be let in", agent);
        announce();
        return request.id();
    }

    /** Holds {@code change} until the user agrees; answers the id to ask {@link #outcome} with. */
    public String hold(String agent, String agentId, String summary, List<String> details, Change change) {
        return hold(Kind.change, agent, agentId, summary, details, change, null);
    }

    /**
     * Runs something for the agent with {@code agentId} once the user agrees, or right away when they let it do exactly
     * this again; answers how it went, or the id to ask {@link #outcome} with.
     */
    AgentEditor.Change run(String agent, String agentId, String summary, List<String> details, JsonNode content, Change change) {
        var grant = new Grant(agentId, summary, List.copyOf(details), content.deepCopy());
        synchronized (this) {
            if (!granted.contains(grant)) {
                return new AgentEditor.Change(AgentEditor.ASKED, hold(Kind.run, agent, agentId, summary, details, change, grant));
            }
        }
        log.info("Agent '{}' does again what the user allowed: {}", agent, summary);
        return AgentEditor.Change.done(change.apply());
    }

    /** Has the agent with {@code agentId} (null: every agent) ask again for everything it runs. */
    public synchronized void askAgain(@Nullable String agentId) {
        granted.removeIf(g -> agentId == null || g.agentId().equals(agentId));
    }

    private String hold(Kind kind, String agent, String agentId, String summary, List<String> details, Change change, @Nullable Grant again) {
        // names an agent can set must not push what runs out of sight
        var request = new AgentRequestDto(UUID.randomUUID().toString(), kind, agent, RunsThings.visible(summary),
                details.stream().map(RunsThings::visible).toList());
        add(new Waiting(request, agentId, change, null, again));
        log.info("Agent '{}' asks for something that runs things: {}", agent, summary);
        announce();
        return request.id();
    }

    /** Takes back a question that no longer matters; does nothing once it was answered. */
    void withdraw(String id) {
        synchronized (this) {
            if (waiting.remove(id) == null) {
                return;
            }
        }
        announce();
    }

    private synchronized void add(Waiting request) {
        if (waiting.size() >= MAX_WAITING) {
            throw new AgentException("The user already has " + MAX_WAITING + " requests to answer in PCPanel; wait until they have");
        }
        waiting.put(request.request().id(), request);
    }

    /** The user's answer to request {@code id}; the text says what happened. Null when there is no such request (any more). */
    @Nullable
    public Outcome answer(String id, Answer answer) {
        var allow = answer.allow();
        Waiting request;
        synchronized (this) {
            request = waiting.remove(id);
            if (request == null) {
                return null;
            }
            outcomes.put(id, new Outcome(request.agentId(), RUNNING, "The user agreed; it is being done now"));
            if (allow && answer.again() && request.again() != null) {
                granted.add(request.again());
            }
        }
        announce();
        var agentId = request.agentId();
        Outcome outcome;
        if (request.connect() != null) {
            request.connect().accept(answer);
            outcome = new Outcome(agentId, allow ? "done" : "refused", "");
        } else {
            outcome = allow ? apply(request) : new Outcome(agentId, "refused", "The user did not agree to this");
        }
        synchronized (this) {
            outcomes.put(id, outcome);
            notifyAll();
        }
        return outcome;
    }

    private static Outcome apply(Waiting request) {
        var agentId = request.agentId();
        try {
            return new Outcome(agentId, "done", request.change().apply());
        } catch (AgentException e) {
            return new Outcome(agentId, "failed", e.getMessage());
        } catch (RuntimeException e) {
            log.error("Unable to do what an agent asked for", e);
            return new Outcome(agentId, "failed", "PCPanel could not do this");
        }
    }

    /** {@link #outcome}, waiting at most {@code millis} for the user's answer and for what it starts to be done. */
    @Nullable
    public synchronized Outcome await(String agentId, String id, long millis) {
        var deadline = System.currentTimeMillis() + millis;
        var outcome = outcome(agentId, id);
        while (outcome != null && List.of(WAITING, RUNNING).contains(outcome.state())) {
            var left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                break;
            }
            try {
                wait(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            outcome = outcome(agentId, id);
        }
        return outcome;
    }

    /** How a request of agent {@code agentId} went: waiting, running, done, refused or failed; null when it has no such request. */
    @Nullable
    public synchronized Outcome outcome(String agentId, String id) {
        var request = waiting.get(id);
        var outcome = request == null ? outcomes.get(id) : new Outcome(request.agentId(), WAITING, "The user has not answered yet in PCPanel");
        return outcome == null || !agentId.equals(outcome.agentId()) ? null : outcome;
    }

    /** Drops everything that waits, for when agents are switched off. */
    public void dropAll() {
        drop(w -> true);
    }

    /** Drops what agents other than {@code agentIds} wait for, for when one is removed. */
    public void keepOnly(Set<String> agentIds) {
        drop(w -> w.agentId() != null && !agentIds.contains(w.agentId()));
    }

    private void drop(Predicate<Waiting> which) {
        var dropped = new ArrayList<Waiting>();
        synchronized (this) {
            waiting.values().removeIf(w -> which.test(w) && dropped.add(w));
            notifyAll();
        }
        dropped.stream().filter(w -> w.connect() != null).forEach(w -> w.connect().accept(Answer.NO));
        if (!dropped.isEmpty()) {
            announce();
        }
    }

    private void announce() {
        changed.fire(new AgentRequestsChangedEvent(waiting()));
    }
}
