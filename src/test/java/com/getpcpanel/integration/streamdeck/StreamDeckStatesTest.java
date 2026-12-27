package com.getpcpanel.integration.streamdeck;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.streamdeck.StreamDeckService.Deck;
import com.getpcpanel.integration.streamdeck.command.CommandStreamDeckAction;
import com.getpcpanel.integration.volume.mutecolor.MuteOverridesDirtyEvent;
import com.getpcpanel.integration.volume.mutecolor.MuteStateResolver;

import dev.niels.streamdeck.StreamDeckAction;
import jakarta.enterprise.event.Event;

class StreamDeckStatesTest {
    private final AtomicLong now = new AtomicLong();
    private final AtomicInteger fired = new AtomicInteger();
    private final AtomicInteger told = new AtomicInteger();
    private final Queue<Runnable> scheduled = new ArrayDeque<>();
    private Deck deck;
    private StreamDeckStates states;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        now.set(1_000_000);
        fired.set(0);
        told.set(0);
        scheduled.clear();
        deck = mute(0);
        var service = Mockito.mock(StreamDeckService.class);
        Mockito.when(service.deck()).thenAnswer(i -> deck);
        Event<MuteOverridesDirtyEvent> event = Mockito.mock(Event.class);
        Mockito.doAnswer(i -> fired.incrementAndGet()).when(event).fire(Mockito.any());
        Event<StateChangedEvent> stateEvent = Mockito.mock(Event.class);
        Mockito.doAnswer(i -> told.incrementAndGet()).when(stateEvent).fire(new StateChangedEvent(Source.streamDeck));
        states = new StreamDeckStates(service, event, stateEvent, now::get) {
            @Override
            void start() {
                // The tests make the rounds themselves.
            }

            @Override
            void schedule(Runnable task, long millis) {
                scheduled.add(task);
            }
        };
    }

    private static Deck mute(int state) {
        return new Deck(StreamDeckState.ready, List.of(
                new StreamDeckAction("mute", "", "Toggle Mute", "", 0, 0, state, List.of("", "")),
                new StreamDeckAction("site", "", "Website", "", 0, 1, 0, List.of(""))));
    }

    @Test
    void aChangeIsReportedOnce() {
        assertEquals(Optional.empty(), states.stateOf("mute"));
        assertEquals(StreamDeckStates.POLL_MILLIS, states.tick());
        states.tick();
        assertEquals(1, fired.get());
        assertEquals(Optional.of(0), states.stateOf("mute"));
        deck = mute(1);
        states.tick();
        assertEquals(2, fired.get());
        assertEquals(Optional.of(1), states.stateOf("mute"));
        assertEquals(Optional.empty(), states.stateOf("site"), "an action with a single state is never on or off");
    }

    @Test
    void anyDifferenceIsToldAndARepeatIsNot() {
        states.stateOf("mute");
        states.tick();
        states.tick();
        assertEquals(1, told.get());

        deck = new Deck(StreamDeckState.ready, List.of(new StreamDeckAction("mute", "", "Renamed", "", 0, 0, 0, List.of("", ""))));
        states.tick();
        assertEquals(2, told.get(), "a new title shows in a text");

        deck = new Deck(StreamDeckState.notRunning, List.of());
        states.tick();
        states.tick();
        assertEquals(3, told.get());
    }

    @Test
    void withoutStreamDeckNothingIsOnAndItLooksLessOften() {
        states.stateOf("mute");
        states.tick();
        deck = new Deck(StreamDeckState.notRunning, List.of());
        assertEquals(StreamDeckStates.RETRY_MILLIS, states.tick());
        assertEquals(Optional.empty(), states.stateOf("mute"));
    }

    @Test
    void itStopsOnceNoLightAsksAnyMore() {
        states.stateOf("mute");
        states.tick();
        now.addAndGet(StreamDeckStates.RENEW_MILLIS + 1);
        assertEquals(StreamDeckStates.POLL_MILLIS, states.tick());
        states.tick();
        assertEquals(2, fired.get(), "the lights are made to ask again, once");
        now.addAndGet(StreamDeckStates.RENEW_MILLIS);
        assertEquals(-1, states.tick());
    }

    @Test
    void afterAPressTheNewStateIsHandedOverOnceItIsThere() {
        var shown = new ArrayList<String>();
        states.afterPress(deck.actions().getFirst(), now -> shown.add(StreamDeckNames.nameAndState(now)));
        scheduled.remove().run();
        assertEquals(List.of(), shown, "the plugin has not reacted yet");
        deck = mute(1);
        scheduled.remove().run();
        assertEquals(List.of("Toggle Mute · State 2"), shown);
        assertEquals(0, scheduled.size());
    }

    @Test
    void anActionThatKeepsItsStateIsHandedOverAsWell() {
        var shown = new ArrayList<String>();
        states.afterPress(deck.actions().getFirst(), now -> shown.add(StreamDeckNames.nameAndState(now)));
        for (var i = 0; i < StreamDeckStates.PRESS_READS; i++) {
            scheduled.remove().run();
        }
        states.afterPress(deck.actions().getLast(), now -> shown.add(StreamDeckNames.nameAndState(now)));
        scheduled.remove().run();
        assertEquals(List.of("Toggle Mute · State 1", "Website"), shown);
        assertEquals(0, scheduled.size());
    }

    @Test
    void aLightFollowsTheOwnActionOrANamedOneAndState() {
        deck = mute(1);
        states.stateOf("mute");
        states.tick();
        var resolver = new StreamDeckMuteResolver(states);
        assertEquals(Optional.of(true), resolver.resolve(button("mute"), MuteStateResolver.FOLLOW), "the second state is on");
        assertEquals(Optional.empty(), resolver.resolve(button("gone"), MuteStateResolver.FOLLOW));
        assertEquals(Optional.of(true), resolver.resolve(Commands.EMPTY, "StreamDeck: mute, 2"));
        assertEquals(Optional.of(false), resolver.resolve(Commands.EMPTY, "StreamDeck: mute, 1"));
        assertEquals(Optional.empty(), resolver.resolve(button("mute"), "Speakers"));
    }

    private static Commands button(String actionId) {
        return new Commands(List.of(new CommandStreamDeckAction(actionId, "")), CommandsType.allAtOnce);
    }
}
