package com.getpcpanel.integration.streamdeck;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import com.getpcpanel.commands.IconService;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.util.concurrent.AppThreads;
import com.getpcpanel.util.image.ArgbImage;

import dev.niels.streamdeck.StreamDeckAction;
import dev.niels.streamdeck.StreamDeckClient;
import dev.niels.streamdeck.StreamDeckException;
import dev.niels.streamdeck.StreamDeckException.Reason;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Presses actions on Stream Deck's MCP Deck, through the MCP server the Stream Deck app ships. Nothing runs while the
 * integration is switched off, nor until a button or the action editor first asks for it; connecting takes some tens of milliseconds, so a connection that
 * ended (Stream Deck was closed) is simply made again on the next use.
 */
@Log4j2
@ApplicationScoped
public class StreamDeckService {
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final double KEY_ROUNDING = 0.2;

    private final StreamDeckApp app;
    private final BooleanSupplier enabled;
    /** Presses run here in order, so a Stream Deck that does not answer never holds up the command thread. */
    private final ExecutorService presses = Executors.newSingleThreadExecutor(AppThreads.factory("stream-deck-press", true));
    @Nullable private StreamDeckClient client;

    @Inject
    public StreamDeckService(StreamDeckApp app, SaveService saveService) {
        this(app, () -> saveService.get().isStreamDeckEnabled());
    }

    StreamDeckService(StreamDeckApp app, BooleanSupplier enabled) {
        this.app = app;
        this.enabled = enabled;
    }

    /** Switching the integration off ends the connection, once a press that is under way is done. */
    void onSaveChanged(@Observes SaveEvent event) {
        if (!event.save().isStreamDeckEnabled() && !presses.isShutdown()) {
            presses.execute(this::disconnect);
        }
    }

    /** What the MCP Deck holds now; {@code actions} is empty unless {@code state} is {@link StreamDeckState#ready}. */
    public record Deck(StreamDeckState state, List<StreamDeckAction> actions) {
        private Deck(StreamDeckState state) {
            this(state, List.of());
        }
    }

    /**
     * How a press went.
     *
     * @param result {@link StreamDeckState#ready} when Stream Deck pressed it, else what stood in the way
     * @param before the action as it was right before the press; empty when it is not on the deck
     */
    public record Press(StreamDeckState result, Optional<StreamDeckAction> before) {
    }

    /** Presses the action in the background, the way a key on a Stream Deck does; done once Stream Deck answered or failed to. */
    public CompletableFuture<Press> press(String actionId, String name) {
        return CompletableFuture.supplyAsync(() -> pressNow(actionId, name), presses);
    }

    synchronized Press pressNow(String actionId, String name) {
        try {
            return new Press(StreamDeckState.ready, withClient(deck -> {
                var before = StreamEx.of(deck.actions()).findFirst(a -> a.id().equals(actionId));
                deck.press(actionId);
                return before;
            }));
        } catch (NotAvailableException e) {
            log.warn("Stream Deck action '{}' not pressed: {}", name, e.state);
            return new Press(e.state, Optional.empty());
        } catch (StreamDeckException e) {
            log.warn("Stream Deck action '{}' not pressed: {}", name, e.getMessage());
            return new Press(stateOf(e), Optional.empty());
        }
    }

    private static StreamDeckState stateOf(StreamDeckException e) {
        return e.getReason() == Reason.deckOff ? StreamDeckState.deckOff : StreamDeckState.unavailable;
    }

    public synchronized Deck deck() {
        try {
            return new Deck(StreamDeckState.ready, withClient(StreamDeckClient::actions));
        } catch (NotAvailableException e) {
            return new Deck(e.state);
        } catch (StreamDeckException e) {
            log.debug("Could not list the Stream Deck actions: {}", e.getMessage());
            return new Deck(stateOf(e));
        }
    }

    /** The picture of the action's kind, with rounded corners like a key; empty when Stream Deck has none or cannot be asked. */
    public synchronized Optional<ArgbImage> picture(String actionId) {
        try {
            return withClient(deck -> deck.picture(actionId)).map(IconService::decodeImageDataUri).map(picture -> picture.rounded(KEY_ROUNDING));
        } catch (NotAvailableException e) {
            return Optional.empty();
        } catch (StreamDeckException e) {
            log.debug("Could not get the picture of a Stream Deck action: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private interface Request<T> {
        T send(StreamDeckClient client) throws StreamDeckException;
    }

    /**
     * Only a request Stream Deck refused for its session is sent again: after any other failure the action may have
     * been pressed already.
     */
    private <T> T withClient(Request<T> request) throws StreamDeckException, NotAvailableException {
        try {
            return request.send(connected());
        } catch (StreamDeckException e) {
            if (e.getReason() == Reason.sessionExpired) {
                disconnect();
                return request.send(connected());
            }
            if (e.getReason() == Reason.failed) {
                disconnect();
            }
            throw e;
        }
    }

    private StreamDeckClient connected() throws StreamDeckException, NotAvailableException {
        if (!enabled.getAsBoolean()) {
            throw new NotAvailableException(StreamDeckState.disabled);
        }
        if (client != null && client.isOpen()) {
            return client;
        }
        var found = app.find();
        if (found.server().isEmpty()) {
            throw new NotAvailableException(StreamDeckState.notInstalled);
        }
        if (!found.running()) {
            throw new NotAvailableException(StreamDeckState.notRunning);
        }
        try {
            var server = app.start(found.server().get());
            client = new StreamDeckClient(server.getInputStream(), server.getOutputStream(), TIMEOUT);
            return client;
        } catch (IOException e) {
            throw new StreamDeckException(Reason.failed, "Could not start " + found.server().get() + ": " + e.getMessage());
        }
    }

    private synchronized void disconnect() {
        if (client != null) {
            client.close();
            client = null;
        }
    }

    @PreDestroy
    void stop() {
        presses.shutdownNow();
        disconnect();
    }

    /** There is no Stream Deck to talk to. */
    private static final class NotAvailableException extends Exception {
        private final transient StreamDeckState state;

        private NotAvailableException(StreamDeckState state) {
            super(state.name());
            this.state = state;
        }
    }
}
