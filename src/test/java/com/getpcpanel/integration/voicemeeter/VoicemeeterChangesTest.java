package com.getpcpanel.integration.voicemeeter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.concurrent.VirtualScheduler;

import jakarta.enterprise.event.Event;

/** How soon a change in VoiceMeeter, which tells of none by itself, is noticed. */
class VoicemeeterChangesTest {
    private VirtualScheduler time;
    private VoicemeeterAPI api;
    private Voicemeeter sut;
    private List<Object> fired;
    private boolean dirty;
    private boolean gone;
    private int checks;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws VoicemeeterException {
        time = new VirtualScheduler();
        fired = new ArrayList<>();
        dirty = false;
        gone = false;
        var save = new Save();
        save.setVoicemeeterEnabled(true);
        api = mock(VoicemeeterAPI.class);
        when(api.getVoicemeeterType()).thenReturn(2);
        when(api.areParametersDirty()).thenAnswer(i -> {
            checks++;
            if (gone) {
                throw new VoicemeeterException("gone", true);
            }
            var was = dirty;
            dirty = false;
            return was;
        });
        sut = new Voicemeeter(time);
        sut.clock = () -> time.now() / 1_000_000;
        sut.save = mock(SaveService.class);
        when(sut.save.get()).thenReturn(save);
        sut.api = api;
        Event<Object> events = mock(Event.class);
        doAnswer(i -> fired.add(i.getArgument(0))).when(events).fire(any());
        sut.eventBus = events;
        sut.login();
        fired.clear();
        checks = 0;
    }

    @Test
    void whileSomethingShowsItAChangeIsNoticedWithin100Ms() {
        sut.asked();
        time.advanceMillis(350);
        assertEquals(List.of(), fired, "nothing changed");

        dirty = true;
        time.advanceMillis(100);
        time.advanceMillis(200);
        assertEquals(List.of(new VoiceMeeterDirtyEvent()), fired);
    }

    @Test
    void itStopsOnceNothingAsksAndStartsAgainWhenAsked() {
        sut.asked();
        sut.asked();
        time.advanceMillis(1_000);
        assertEquals(10, checks, "asking twice starts one round");
        time.advanceMillis(10_000);
        var stopped = checks;
        time.advanceMillis(10_000);
        assertEquals(stopped, checks);

        sut.asked();
        time.advanceMillis(100);
        assertEquals(stopped + 1, checks);
    }

    @Test
    void nothingIsLookedForUnlessAsked() {
        time.advanceMillis(5_000);
        assertEquals(0, checks);
    }

    @Test
    void aLostConnectionIsToldOnce() {
        gone = true;
        sut.asked();
        time.advanceMillis(1_000);

        assertEquals(List.of(new StateChangedEvent(Source.voicemeeter)), fired);
    }

    @Test
    @SuppressWarnings("unchecked")
    void whatIsToldOfAChangeComesAfterTheMuteStatesAreRead() {
        var service = new VoiceMeeterMuteService();
        service.voiceMeeter = sut;
        Event<Object> events = mock(Event.class);
        doAnswer(i -> fired.add(i.getArgument(0))).when(events).fire(any());
        service.eventBus = events;

        service.onVoiceMeeterDirty(new VoiceMeeterDirtyEvent());

        assertEquals(new StateChangedEvent(Source.voicemeeter), fired.getLast());
        assertEquals(1, fired.stream().filter(StateChangedEvent.class::isInstance).count());
    }
}
