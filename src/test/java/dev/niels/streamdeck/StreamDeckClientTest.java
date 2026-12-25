package dev.niels.streamdeck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.niels.streamdeck.StreamDeckException.Reason;

class StreamDeckClientTest {
    private static StreamDeckClient connect(FakeStreamDeck server, long timeoutMs) throws Exception {
        return new StreamDeckClient(server.responses(), server.requests(), Duration.ofMillis(timeoutMs));
    }

    private static Reason reasonOfPress(String answer) throws Exception {
        try (var client = connect(new FakeStreamDeck(tool -> answer), 5_000)) {
            return assertThrows(StreamDeckException.class, () -> client.press("a")).getReason();
        }
    }

    @Test
    void listsTheKeysAndLeavesDialsOut() throws Exception {
        try (var client = connect(new FakeStreamDeck(tool -> FakeStreamDeck.TWO_ACTIONS), 5_000)) {
            assertEquals(List.of("b", "a"), client.actions().stream().map(StreamDeckAction::id).toList());
            assertEquals(new StreamDeckAction("a", "", "Toggle Mute", "", 0, 0, 1, List.of("Off", "")), client.actions().get(1));
        }
    }

    @Test
    void tellsAnEmptyDeckFromOneThatIsOff() throws Exception {
        var server = new FakeStreamDeck(tool -> FakeStreamDeck.NO_ACTIONS);
        try (var client = connect(server, 5_000)) {
            assertEquals(List.of(), client.actions());
            server.deckOn = false;
            assertEquals(Reason.deckOff, assertThrows(StreamDeckException.class, client::actions).getReason());
        }
    }

    @Test
    void pressesTheActionByItsId() throws Exception {
        var server = new FakeStreamDeck(tool -> FakeStreamDeck.OK);
        try (var client = connect(server, 5_000)) {
            client.press("a");
        }
        assertEquals(List.of("action_execute:a"), server.calls);
    }

    @Test
    void tellsStreamDecksErrorsApart() throws Exception {
        assertEquals(Reason.deckOff, reasonOfPress(FakeStreamDeck.error("No AI device found")));
        assertEquals(Reason.actionMissing, reasonOfPress(FakeStreamDeck.error("Action not found")));
        assertEquals(Reason.sessionExpired, reasonOfPress(FakeStreamDeck.error("error: unknown_generation_id")));
        assertEquals(Reason.failed, reasonOfPress(FakeStreamDeck.error("Something else")));
    }

    @Test
    void anUnansweredRequestEndsAtTheDeadline() throws Exception {
        try (var client = connect(new FakeStreamDeck(tool -> null), 300)) {
            assertEquals(Reason.failed, assertThrows(StreamDeckException.class, () -> client.press("a")).getReason());
        }
    }

    @Test
    void aClosedClientRefusesRequests() throws Exception {
        var client = connect(new FakeStreamDeck(tool -> FakeStreamDeck.OK), 5_000);
        client.close();
        assertFalse(client.isOpen());
        assertThrows(StreamDeckException.class, () -> client.press("a"));
    }
}
