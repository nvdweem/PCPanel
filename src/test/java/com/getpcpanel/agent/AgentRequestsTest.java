package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.enterprise.event.Event;

class AgentRequestsTest {
    private static final String AGENT = "claude-code";
    private AgentRequests requests;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        requests = new AgentRequests(mock(Event.class));
    }

    @Test
    void tellsWhoAskedWhetherTheUserLetsTheAgentIn() {
        var answers = new ArrayList<Boolean>();
        var first = requests.connect(AGENT, answer -> answers.add(answer.allow()));
        var second = requests.connect(AGENT, answer -> answers.add(answer.allow()));
        assertTrue(answers.isEmpty());
        requests.answer(first, new AgentRequests.Answer(true, false, false, false));
        requests.answer(second, new AgentRequests.Answer(false, false, false, false));
        assertEquals(List.of(true, false), answers);
        assertTrue(requests.waiting().isEmpty());
    }

    @Test
    void takesNoMoreThanTheUserWillRead() {
        for (var i = 0; i < AgentRequests.MAX_WAITING; i++) {
            requests.connect(AGENT, allowed -> {});
        }
        assertThrows(AgentException.class, () -> requests.connect(AGENT, allowed -> {}));
    }

    @Test
    void aHeldChangeIsMadeOnceTheUserAgrees() {
        var made = new AtomicInteger();
        var id = requests.hold(AGENT, "Knob 1", List.of("Opens calc.exe"), () -> "made " + made.incrementAndGet());
        assertEquals(0, made.get());
        assertEquals("waiting", requests.outcome(AGENT, id).state());
        assertNull(requests.outcome("other", id));
        requests.answer(id, new AgentRequests.Answer(true, false, false, false));
        assertEquals(1, made.get());
        assertEquals("done", requests.outcome(AGENT, id).state());
        assertNull(requests.answer(id, new AgentRequests.Answer(true, false, false, false)));
        assertEquals(1, made.get());
    }

    @Test
    void aRefusedOrImpossibleChangeIsReported() {
        var refused = requests.hold(AGENT, "Knob 1", List.of(), () -> "made");
        requests.answer(refused, new AgentRequests.Answer(false, false, false, false));
        assertEquals("refused", requests.outcome(AGENT, refused).state());
        var failed = requests.hold(AGENT, "Knob 1", List.of(), () -> {
            throw new AgentException("Knob 1 changed meanwhile");
        });
        requests.answer(failed, new AgentRequests.Answer(true, false, false, false));
        assertEquals("failed", requests.outcome(AGENT, failed).state());
        assertEquals("Knob 1 changed meanwhile", requests.outcome(AGENT, failed).message());
    }

    @Test
    void switchingOffDropsWhatWaits() {
        var answers = new ArrayList<Boolean>();
        requests.connect(AGENT, answer -> answers.add(answer.allow()));
        var id = requests.hold(AGENT, "Knob 1", List.of(), () -> "made");
        requests.drop(null);
        assertEquals(List.of(false), answers);
        assertTrue(requests.waiting().isEmpty());
        assertNull(requests.answer(id, new AgentRequests.Answer(true, false, false, false)));
    }

    @Test
    void whatTheUserAllowsAgainRunsWithoutAskingForThatAgentOnly() {
        var ran = new AtomicInteger();
        AgentRequests.Change work = () -> "ran " + ran.incrementAndGet();
        var asked = requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs calc"), work);
        requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, true));
        assertEquals("ran 2", requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs calc"), work).result());

        assertEquals(1, List.of(requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs rm"), work)).size());
        requests.run(AGENT, "id2", "Run 'Command' now", List.of("Runs calc"), work);
        assertEquals(2, requests.waiting().size());

        requests.askAgain("id1");
        requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs calc"), work);
        assertEquals(3, requests.waiting().size());
        assertEquals(2, ran.get());
    }

    @Test
    void allowingOnceAsksAgain() {
        var asked = requests.run(AGENT, "id1", "Run", List.of("Runs calc"), () -> "ran");
        requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, false));
        assertEquals(AgentEditor.ASKED, requests.run(AGENT, "id1", "Run", List.of("Runs calc"), () -> "ran").result());
        var refused = requests.waiting().getFirst().id();
        requests.answer(refused, new AgentRequests.Answer(false, false, false, true));
        assertEquals(AgentEditor.ASKED, requests.run(AGENT, "id1", "Run", List.of("Runs calc"), () -> "ran").result());
    }

    @Test
    void waitsUntilTheUserAnsweredAndItIsDone() throws Exception {
        var id = requests.hold(AGENT, "Knob 1", List.of(), () -> {
            assertEquals("running", requests.outcome(AGENT, waitingId.get()).state());
            return "made";
        });
        waitingId.set(id);
        assertEquals("waiting", requests.await(AGENT, id, 20).state());
        assertNull(requests.await("other", id, 5_000));
        var user = Thread.ofVirtual().start(() -> requests.answer(id, new AgentRequests.Answer(true, false, false, false)));
        assertEquals("made", requests.await(AGENT, id, 10_000).message());
        user.join();
    }

    private final java.util.concurrent.atomic.AtomicReference<String> waitingId = new java.util.concurrent.atomic.AtomicReference<>();
}
