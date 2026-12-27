package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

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
    private static final String WAITING = "waiting";
    private static final String RUNNING = "running";

    /** How a change the user had to agree to went. */
    public record Outcome(String agent, String state, String message) {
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

    /** What the user lets an agent do again without asking: the same thing, running the same. */
    private record Grant(String agentId, String summary, List<String> details) {
    }

    private record Waiting(AgentRequestDto request, @Nullable Change change, @Nullable Consumer<Answer> connect, @Nullable Grant again) {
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
        add(new Waiting(request, null, answered, null));
        log.info("Agent '{}' asks to be let in", agent);
        announce();
        return request.id();
    }

    /** Holds {@code change} until the user agrees; answers the id to ask {@link #outcome} with. */
    public String hold(String agent, String summary, List<String> details, Change change) {
        return hold(Kind.change, agent, summary, details, change, null);
    }

    /**
     * Runs something for the agent with {@code agentId} once the user agrees, or right away when they let it do exactly
     * this again; answers how it went, or the id to ask {@link #outcome} with.
     */
    AgentEditor.Change run(String agent, String agentId, String summary, List<String> details, Change change) {
        var grant = new Grant(agentId, summary, List.copyOf(details));
        synchronized (this) {
            if (!granted.contains(grant)) {
                return new AgentEditor.Change(AgentEditor.ASKED, hold(Kind.run, agent, summary, details, change, grant));
            }
        }
        log.info("Agent '{}' does again what the user allowed: {}", agent, summary);
        return AgentEditor.Change.done(change.apply());
    }

    /** Has the agent with {@code agentId} (null: every agent) ask again for everything it runs. */
    public synchronized void askAgain(@Nullable String agentId) {
        granted.removeIf(g -> agentId == null || g.agentId().equals(agentId));
    }

    private String hold(Kind kind, String agent, String summary, List<String> details, Change change, @Nullable Grant again) {
        var request = new AgentRequestDto(UUID.randomUUID().toString(), kind, agent, summary, List.copyOf(details));
        add(new Waiting(request, change, null, again));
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
            outcomes.put(id, new Outcome(request.request().agent(), RUNNING, "The user agreed; it is being done now"));
            if (allow && answer.again() && request.again() != null) {
                granted.add(request.again());
            }
        }
        announce();
        var agent = request.request().agent();
        Outcome outcome;
        if (request.connect() != null) {
            request.connect().accept(answer);
            outcome = new Outcome(agent, allow ? "done" : "refused", "");
        } else {
            outcome = allow ? apply(request) : new Outcome(agent, "refused", "The user did not agree to this");
        }
        synchronized (this) {
            outcomes.put(id, outcome);
            notifyAll();
        }
        return outcome;
    }

    private static Outcome apply(Waiting request) {
        var agent = request.request().agent();
        try {
            return new Outcome(agent, "done", request.change().apply());
        } catch (AgentException e) {
            return new Outcome(agent, "failed", e.getMessage());
        } catch (RuntimeException e) {
            log.error("Unable to do what an agent asked for", e);
            return new Outcome(agent, "failed", "PCPanel could not do this");
        }
    }

    /** {@link #outcome}, waiting at most {@code millis} for the user's answer and for what it starts to be done. */
    @Nullable
    public synchronized Outcome await(String agent, String id, long millis) {
        var deadline = System.currentTimeMillis() + millis;
        var outcome = outcome(agent, id);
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
            outcome = outcome(agent, id);
        }
        return outcome;
    }

    /** How {@code agent}'s request went: waiting, running, done, refused or failed; null when it has no such request. */
    @Nullable
    public synchronized Outcome outcome(String agent, String id) {
        var request = waiting.get(id);
        var outcome = request == null ? outcomes.get(id) : new Outcome(request.request().agent(), WAITING, "The user has not answered yet in PCPanel");
        return outcome == null || !outcome.agent().equals(agent) ? null : outcome;
    }

    /**
     * Drops what is waiting, for when agents are switched off or one is removed; {@code agent} null is all of them.
     */
    public void drop(@Nullable String agent) {
        var dropped = new ArrayList<Waiting>();
        synchronized (this) {
            waiting.values().removeIf(w -> (agent == null || agent.equals(w.request().agent())) && dropped.add(w));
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
