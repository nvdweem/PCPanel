package com.getpcpanel.integration.obs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;

import jakarta.enterprise.event.Event;

class OBSOutputsTest {
    private static final StateChangedEvent CHANGED = new StateChangedEvent(Source.obs);
    private static final ObsOutput.State ON = new ObsOutput.State(true, false);

    @Test
    @SuppressWarnings("unchecked")
    void anOutputThatStartsOrStopsIsToldOnce() {
        var fired = new ArrayList<Object>();
        Event<StateChangedEvent> events = mock(Event.class);
        doAnswer(i -> fired.add(i.getArgument(0))).when(events).fire(any());
        var obs = new OBS();
        obs.stateEvent = events;
        var output = ObsOutput.values()[0];

        obs.outputsTold(Map.of(output, ObsOutput.State.OFF));
        assertEquals(List.of(), fired, "off is what it was taken to be");

        obs.outputsTold(Map.of(output, ON));
        obs.outputsTold(Map.of(output, ON));
        assertEquals(List.of(CHANGED), fired);

        obs.outputsTold(Map.of(output, ObsOutput.State.OFF));
        assertEquals(List.of(CHANGED, CHANGED), fired);
    }
}
