package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import jakarta.enterprise.event.Event;

class AgentRequestsTest {
    private static final String AGENT = "claude-code";
    @TempDir Path dir;
    private AgentAccess access;
    private AgentRequests requests;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws IOException {
        var file = dir.resolve(AgentAccess.FILE);
        Files.deleteIfExists(file);
        access = new AgentAccess(file);
        access.setEnabled(true);
        access.newKey();
        requests = new AgentRequests(access, mock(Event.class));
    }

    @Test
    void aNewAgentIsLetInOnlyAfterTheUserAgrees() {
        var answer = requests.letIn(AGENT);
        assertFalse(answer.isDone());
        assertFalse(access.isLetIn(AGENT));
        requests.answer(requests.waiting().getFirst().id(), true);
        assertTrue(answer.join());
        assertTrue(access.isLetIn(AGENT));
        assertTrue(requests.letIn(AGENT).join());
        assertTrue(requests.waiting().isEmpty());
    }

    @Test
    void askingAgainJoinsTheOpenQuestion() {
        var first = requests.letIn(AGENT);
        first.cancel(true);
        var second = requests.letIn(AGENT);
        assertEquals(1, requests.waiting().size());
        requests.answer(requests.waiting().getFirst().id(), true);
        assertTrue(second.join());
    }

    @Test
    void aRefusedAgentStaysOutAndDoesNotAskAgainAtOnce() {
        var answer = requests.letIn(AGENT);
        requests.answer(requests.waiting().getFirst().id(), false);
        assertFalse(answer.join());
        assertFalse(access.isLetIn(AGENT));
        assertFalse(requests.letIn(AGENT).join());
        assertTrue(requests.waiting().isEmpty());
    }

    @Test
    void aHeldChangeIsMadeOnceTheUserAgrees() {
        var made = new AtomicInteger();
        var id = requests.hold(AGENT, "Knob 1", List.of("Opens calc.exe"), () -> "made " + made.incrementAndGet());
        assertEquals(0, made.get());
        assertEquals("waiting", requests.outcome(AGENT, id).state());
        assertNull(requests.outcome("other", id));
        requests.answer(id, true);
        assertEquals(1, made.get());
        assertEquals("done", requests.outcome(AGENT, id).state());
        assertNull(requests.answer(id, true));
        assertEquals(1, made.get());
    }

    @Test
    void aRefusedOrImpossibleChangeIsReported() {
        var refused = requests.hold(AGENT, "Knob 1", List.of(), () -> "made");
        requests.answer(refused, false);
        assertEquals("refused", requests.outcome(AGENT, refused).state());
        var failed = requests.hold(AGENT, "Knob 1", List.of(), () -> {
            throw new AgentException("Knob 1 changed meanwhile");
        });
        requests.answer(failed, true);
        assertEquals("failed", requests.outcome(AGENT, failed).state());
        assertEquals("Knob 1 changed meanwhile", requests.outcome(AGENT, failed).message());
    }

    @Test
    void switchingOffDropsWhatWaits() {
        var answer = requests.letIn(AGENT);
        var id = requests.hold(AGENT, "Knob 1", List.of(), () -> "made");
        requests.drop(null);
        assertFalse(answer.join());
        assertTrue(requests.waiting().isEmpty());
        assertNull(requests.answer(id, true));
    }
}
