package com.getpcpanel.integration.homeassistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.getpcpanel.integration.homeassistant.command.CommandHomeAssistantAction;
import com.getpcpanel.integration.testutil.FakeCdi;

@ResourceLock("cdi")
class HomeAssistantActionStateTest {
    private static final String TOGGLE = "action: switch.toggle\ntarget:\n  entity_id: switch.fan";
    private static final String TURN_ON = "action: light.turn_on\ntarget:\n  entity_id: light.desk";
    private HomeAssistantStates states;

    @BeforeEach
    void setUp() {
        states = mock(HomeAssistantStates.class);
        FakeCdi.register(HomeAssistantStates.class, states);
    }

    @AfterEach
    void tearDown() {
        FakeCdi.clear();
    }

    @Test
    void aToggleFollowsWhatItSwitches() {
        when(states.state(any(), any())).thenReturn(new HaState("off", Map.of()));
        when(states.state("home", "switch.fan")).thenReturn(new HaState("on", Map.of()));

        assertEquals(true, state(TOGGLE, null));
        assertEquals(false, state(TOGGLE, "light.desk"), "a chosen entity goes first");
        assertEquals(true, state(TURN_ON, " switch.fan "));
    }

    @Test
    void withoutAnEntityOrItsStateNothingIsKnown() {
        assertNull(state(TOGGLE, ""), "Home Assistant told nothing yet");
        when(states.state(any(), any())).thenReturn(new HaState("on", Map.of()));
        assertNull(state(TURN_ON, ""));
    }

    private static Boolean state(String action, String entity) {
        return new CommandHomeAssistantAction("home", action, null, entity).readState("serial", 1);
    }
}
