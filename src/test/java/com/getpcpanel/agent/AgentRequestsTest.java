package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.enterprise.event.Event;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AgentRequestsTest {
    private static final String AGENT = "claude-code";
    private static final JsonNode CALC = content("{'device':'pro','actions':[{'_type':'program.run','command':'calc'}]}");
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
        var id = requests.hold(AGENT, AGENT, "Knob 1", List.of("Opens calc.exe"), () -> "made " + made.incrementAndGet());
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
        var refused = requests.hold(AGENT, AGENT, "Knob 1", List.of(), () -> "made");
        requests.answer(refused, new AgentRequests.Answer(false, false, false, false));
        assertEquals("refused", requests.outcome(AGENT, refused).state());
        var failed = requests.hold(AGENT, AGENT, "Knob 1", List.of(), () -> {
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
        var id = requests.hold(AGENT, AGENT, "Knob 1", List.of(), () -> "made");
        requests.dropAll();
        assertEquals(List.of(false), answers);
        assertTrue(requests.waiting().isEmpty());
        assertNull(requests.answer(id, new AgentRequests.Answer(true, false, false, false)));
    }

    @Test
    void whatTheUserAllowsAgainRunsWithoutAskingForThatAgentOnly() {
        var ran = new AtomicInteger();
        AgentRequests.Change work = () -> "ran " + ran.incrementAndGet();
        var asked = requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs calc"), CALC, work);
        requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, true));
        assertEquals("ran 2", requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs calc"), CALC, work).result());

        assertEquals(1, List.of(requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs rm"), CALC, work)).size());
        requests.run(AGENT, "id2", "Run 'Command' now", List.of("Runs calc"), CALC, work);
        assertEquals(2, requests.waiting().size());

        requests.askAgain("id1");
        requests.run(AGENT, "id1", "Run 'Command' now", List.of("Runs calc"), CALC, work);
        assertEquals(3, requests.waiting().size());
        assertEquals(2, ran.get());
    }

    @Test
    void allowingOnceAsksAgain() {
        var asked = requests.run(AGENT, "id1", "Run", List.of("Runs calc"), CALC, () -> "ran");
        requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, false));
        assertEquals(AgentEditor.ASKED, requests.run(AGENT, "id1", "Run", List.of("Runs calc"), CALC, () -> "ran").result());
        var refused = requests.waiting().getFirst().id();
        requests.answer(refused, new AgentRequests.Answer(false, false, false, true));
        assertEquals(AgentEditor.ASKED, requests.run(AGENT, "id1", "Run", List.of("Runs calc"), CALC, () -> "ran").result());
    }

    @Test
    void waitsUntilTheUserAnsweredAndItIsDone() throws Exception {
        var id = requests.hold(AGENT, AGENT, "Knob 1", List.of(), () -> {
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

    @Test
    void whatTheUserAllowedIsExactlyThatContent() {
        AgentRequests.Change work = () -> "ran";
        var content = content("{'device':'pro','profile':'Main','actions':[{'_type':'streamdeck.action','actionId':'a','actionName':'Lights'}]}");
        var asked = requests.run(AGENT, "id1", "Run", List.of("Runs it"), content, work);
        requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, true));
        var reordered = content("{'actions':[{'actionName':'Lights','actionId':'a','_type':'streamdeck.action'}],'profile':'Main','device':'pro'}");
        assertEquals("ran", requests.run(AGENT, "id1", "Run", List.of("Runs it"), reordered, work).result());

        for (var other : List.of("{'device':'pro','profile':'Main','actions':[{'_type':'streamdeck.action','actionId':'b','actionName':'Lights'}]}",
                "{'device':'other','profile':'Main','actions':[{'_type':'streamdeck.action','actionId':'a','actionName':'Lights'}]}",
                "{'device':'pro','profile':'Game','actions':[{'_type':'streamdeck.action','actionId':'a','actionName':'Lights'}]}")) {
            assertEquals(AgentEditor.ASKED, requests.run(AGENT, "id1", "Run", List.of("Runs it"), content(other), work).result(), other);
        }
    }

    @Test
    void removingAnAgentDropsItsRequestsAndNotThoseOfOneWithTheSameName() {
        var gone = requests.hold(AGENT, "id1", "Knob 1", List.of(), () -> "made");
        var kept = requests.hold(AGENT, "id2", "Knob 2", List.of(), () -> "made");
        requests.connect(AGENT, answer -> {});

        requests.keepOnly(Set.of("id2"));

        assertEquals(2, requests.waiting().size(), "the other agent's and the one asking to be let in");
        assertNull(requests.answer(gone, new AgentRequests.Answer(true, false, false, false)));
        assertNull(requests.outcome("id1", kept), "the same name is not the same agent");
        assertEquals("waiting", requests.outcome("id2", kept).state());
    }

    @Test
    void namesCantPushWhatRunsOutOfSight() {
        requests.hold(AGENT, AGENT, "Add to bank\n\n\n\nx", List.of("Press knob (Main" + "\n".repeat(300) + ") runs calc"), () -> "made");

        var request = requests.waiting().getFirst();
        assertEquals("Add to bank ⏎ x", request.summary());
        assertEquals("Press knob (Main ⏎ ) runs calc", request.details().getFirst());
    }

    private static JsonNode content(String json) {
        return JsonMapper.shared().readTree(json.replace('\'', '"'));
    }
}
