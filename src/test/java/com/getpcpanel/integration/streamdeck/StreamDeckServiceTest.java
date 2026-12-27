package com.getpcpanel.integration.streamdeck;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;

import org.junit.jupiter.api.Test;

import jakarta.enterprise.inject.Vetoed;

import dev.niels.streamdeck.FakeStreamDeck;

class StreamDeckServiceTest {
    private static final Optional<Path> SERVER = Optional.of(Path.of("streamdeck-mcp.exe"));

    /** Hands out the given servers, one per connection. */
    @Vetoed
    private static final class FakeApp extends StreamDeckApp {
        private final Found found;
        private final Queue<FakeStreamDeck> servers;
        private int starts;

        private FakeApp(Found found, FakeStreamDeck... servers) {
            this.found = found;
            this.servers = new ArrayDeque<>(List.of(servers));
        }

        @Override
        public Found find() {
            return found;
        }

        @Override
        public Process start(Path server) throws IOException {
            starts++;
            if (servers.isEmpty()) {
                throw new IOException("no server left");
            }
            return new PipedProcess(servers.remove());
        }
    }

    private static FakeApp running(FakeStreamDeck... servers) {
        return new FakeApp(new StreamDeckApp.Found(true, SERVER), servers);
    }

    private static StreamDeckService service(StreamDeckApp app) {
        return new StreamDeckService(app, () -> true);
    }

    @Test
    void switchedOffItStartsNothing() {
        var app = running();
        var service = new StreamDeckService(app, () -> false);
        assertEquals(StreamDeckState.disabled, service.deck().state());
        service.pressNow("a", "Mute");
        assertEquals(0, app.starts);
    }

    @Test
    void saysWhatIsMissing() throws Exception {
        assertEquals(StreamDeckState.notInstalled, service(new FakeApp(new StreamDeckApp.Found(true, Optional.empty()))).deck().state());
        assertEquals(StreamDeckState.notRunning, service(new FakeApp(new StreamDeckApp.Found(false, SERVER))).deck().state());
        assertEquals(StreamDeckState.unavailable, service(running()).deck().state());
        var off = new FakeStreamDeck(tool -> FakeStreamDeck.error("No AI device found"));
        assertEquals(StreamDeckState.deckOff, service(running(off)).deck().state());
    }

    @Test
    void oneConnectionServesTheListAndPresses() throws Exception {
        var server = new FakeStreamDeck(tool -> "action_execute".equals(tool) ? FakeStreamDeck.OK : FakeStreamDeck.TWO_ACTIONS);
        var app = running(server);
        var service = service(app);
        assertEquals(StreamDeckState.ready, service.deck().state());
        service.pressNow("a", "Mute");
        assertEquals(1, app.starts);
        assertEquals(List.of("action_list_executable", "action_list_executable", "action_execute:a"), server.calls);
    }

    @Test
    void givesTheActionsPicture() throws Exception {
        var service = service(running(new FakeStreamDeck(tool -> FakeStreamDeck.OK)));
        assertEquals(1, service.picture("a").orElseThrow().width());
        assertEquals(Optional.empty(), service.picture("b"));
        assertEquals(Optional.empty(), service.picture("gone"));
    }

    @Test
    void aPressTellsHowItWent() throws Exception {
        var server = new FakeStreamDeck(tool -> "action_execute".equals(tool) ? FakeStreamDeck.OK : FakeStreamDeck.TWO_ACTIONS);
        var press = service(running(server)).pressNow("a", "Mute");
        assertEquals(StreamDeckState.ready, press.result());
        assertEquals(1, press.before().orElseThrow().state());
        assertEquals(StreamDeckState.notRunning, service(new FakeApp(new StreamDeckApp.Found(false, SERVER))).pressNow("a", "Mute").result());
    }

    @Test
    void anExpiredSessionIsRenewedAndThePressRepeated() throws Exception {
        var expired = new FakeStreamDeck(tool -> FakeStreamDeck.error("error: unknown_generation_id"));
        var fresh = new FakeStreamDeck(tool -> FakeStreamDeck.OK);
        service(running(expired, fresh)).pressNow("a", "Mute");
        assertEquals(List.of("action_list_executable", "action_execute:a"), fresh.calls);
    }

    @Test
    void aFailedPressIsNotRepeatedButTheNextOneReconnects() throws Exception {
        var broken = new FakeStreamDeck(tool -> FakeStreamDeck.error("Something else"));
        var fresh = new FakeStreamDeck(tool -> FakeStreamDeck.OK);
        var service = service(running(broken, fresh));
        service.pressNow("a", "Mute");
        assertEquals(List.of(), fresh.calls);
        service.pressNow("a", "Mute");
        assertEquals(List.of("action_list_executable", "action_execute:a"), fresh.calls);
    }

    private static final class PipedProcess extends Process {
        private final FakeStreamDeck server;

        private PipedProcess(FakeStreamDeck server) {
            this.server = server;
        }

        @Override
        public OutputStream getOutputStream() {
            return server.requests();
        }

        @Override
        public InputStream getInputStream() {
            return server.responses();
        }

        @Override
        public InputStream getErrorStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public int waitFor() {
            return 0;
        }

        @Override
        public int exitValue() {
            return 0;
        }

        @Override
        public void destroy() {
            // Nothing to end.
        }
    }
}
