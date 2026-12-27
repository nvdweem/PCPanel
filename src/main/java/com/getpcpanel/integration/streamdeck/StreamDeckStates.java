package com.getpcpanel.integration.streamdeck;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.streamdeck.StreamDeckService.Deck;
import com.getpcpanel.integration.volume.mutecolor.MuteOverridesDirtyEvent;
import com.getpcpanel.util.concurrent.AppThreads;

import dev.niels.streamdeck.StreamDeckAction;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * What is on the MCP Deck and the state each action is in, for the lights and displays that show it. Stream Deck reports no changes (it
 * accepts a subscription and then stays silent), so the whole deck is read twice a second, only while one of them asks.
 *
 * <p>The muted colors ask only when something changed, so after {@link #RENEW_MILLIS} without a question they are
 * made to ask again; when nothing does, reading stops until the next question.
 */
@Log4j2
@ApplicationScoped
public class StreamDeckStates {
    static final long POLL_MILLIS = 500;
    /** Looking for a Stream Deck that is not there lists the running processes, so that happens less often. */
    static final long RETRY_MILLIS = 5_000;
    static final long RENEW_MILLIS = 30_000;
    static final int PRESS_READS = 8;
    private static final long PRESS_READ_MILLIS = 40;
    private static final long STOP = -1;
    private static final Deck UNKNOWN = new Deck(StreamDeckState.unavailable, List.of());

    private final StreamDeckService streamDeck;
    private final Event<MuteOverridesDirtyEvent> changed;
    private final Event<StateChangedEvent> stateChanged;
    private final LongSupplier clock;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(AppThreads.factory("stream-deck-states", true));
    private final AtomicBoolean reading = new AtomicBoolean();
    private volatile Deck deck = UNKNOWN;
    private volatile Map<String, Integer> states = Map.of();
    private volatile long lastAsked;
    /** Only touched on the timer's thread. */
    private boolean renewed;

    @Inject
    public StreamDeckStates(StreamDeckService streamDeck, Event<MuteOverridesDirtyEvent> changed, Event<StateChangedEvent> stateChanged) {
        this(streamDeck, changed, stateChanged, () -> System.nanoTime() / 1_000_000);
    }

    StreamDeckStates(StreamDeckService streamDeck, Event<MuteOverridesDirtyEvent> changed, Event<StateChangedEvent> stateChanged, LongSupplier clock) {
        this.streamDeck = streamDeck;
        this.changed = changed;
        this.stateChanged = stateChanged;
        this.clock = clock;
    }

    /**
     * The state (0-based) the action was last seen in; empty for an action with a single state, one that is not on the
     * deck, or before the first read. Never blocks.
     */
    public Optional<Integer> stateOf(String actionId) {
        ask();
        return Optional.ofNullable(states.get(actionId));
    }

    /** The deck as it was last read; empty before the first read. Never blocks. */
    public Deck deck() {
        ask();
        return deck;
    }

    private void ask() {
        lastAsked = clock.getAsLong();
        start();
    }

    /**
     * Reads the deck after a press until the action changed state, so lights follow the button at once, and then hands
     * over the action as it is now. One that keeps its state is handed over after {@link #PRESS_READS} reads.
     */
    public void afterPress(StreamDeckAction before, Consumer<StreamDeckAction> done) {
        schedule(() -> readAfterPress(before, done, PRESS_READS), PRESS_READ_MILLIS);
    }

    void readAfterPress(StreamDeckAction before, Consumer<StreamDeckAction> done, int readsLeft) {
        read();
        var now = StreamEx.of(deck.actions()).findFirst(a -> a.id().equals(before.id())).orElse(before);
        if (before.states().size() < 2 || now.state() != before.state() || readsLeft <= 1) {
            done.accept(now);
        } else {
            schedule(() -> readAfterPress(before, done, readsLeft - 1), PRESS_READ_MILLIS);
        }
    }

    void start() {
        if (reading.compareAndSet(false, true)) {
            schedule(this::poll, 0);
        }
    }

    private void poll() {
        var wait = RETRY_MILLIS;
        try {
            wait = tick();
        } catch (RuntimeException e) {
            log.warn("Reading the Stream Deck states failed", e);
        }
        if (wait != STOP) {
            schedule(this::poll, wait);
            return;
        }
        reading.set(false);
        if (idleMillis() <= RENEW_MILLIS) { // asked while stopping
            start();
        }
    }

    /** One round; returns how long to wait before the next, or {@link #STOP}. */
    long tick() {
        var idle = idleMillis();
        if (idle > 2 * RENEW_MILLIS) {
            deck = UNKNOWN;
            states = Map.of();
            return STOP;
        }
        if (idle <= RENEW_MILLIS) {
            renewed = false;
        } else if (!renewed) {
            renewed = true;
            changed.fire(new MuteOverridesDirtyEvent());
        }
        return read() ? POLL_MILLIS : RETRY_MILLIS;
    }

    /** Returns whether the deck could be read. */
    private boolean read() {
        var before = deck;
        deck = streamDeck.deck();
        var now = StreamEx.of(deck.actions()).filter(action -> action.states().size() > 1).toMap(StreamDeckAction::id, StreamDeckAction::state);
        if (!now.equals(states)) {
            states = Map.copyOf(now);
            changed.fire(new MuteOverridesDirtyEvent());
        }
        if (!deck.equals(before)) {
            stateChanged.fire(new StateChangedEvent(Source.streamDeck));
        }
        return deck.state() == StreamDeckState.ready;
    }

    private long idleMillis() {
        return clock.getAsLong() - lastAsked;
    }

    void schedule(Runnable task, long millis) {
        try {
            timer.schedule(task, millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("Not reading the Stream Deck states any more, closing down");
        }
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
    }
}
