package com.getpcpanel.integration.streamdeck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.integration.streamdeck.StreamDeckService.Deck;
import com.getpcpanel.integration.streamdeck.StreamDeckTemplateNamespace.ActionView;
import com.getpcpanel.integration.streamdeck.StreamDeckTemplateNamespace.Root;
import com.getpcpanel.integration.streamdeck.StreamDeckTemplateNamespace.TargetView;
import com.getpcpanel.integration.streamdeck.command.CommandStreamDeckAction;
import com.getpcpanel.template.TemplateScope;

import dev.niels.streamdeck.StreamDeckAction;

class StreamDeckTemplateNamespaceTest {
    private static Root root(TemplateScope scope) {
        var states = Mockito.mock(StreamDeckStates.class);
        Mockito.when(states.deck()).thenReturn(new Deck(StreamDeckState.ready, List.of(
                new StreamDeckAction("a", "", "Toggle Mute", 0, 0, 1, List.of("Off", "")),
                new StreamDeckAction("b", "Site", "Website", 0, 1, 0, List.of("")),
                new StreamDeckAction("c", "Site", "Website", 1, 0, 0, List.of("")))));
        return new Root(states, scope);
    }

    private static TemplateScope pressing(String id, int onState) {
        var scope = Mockito.mock(TemplateScope.class);
        Mockito.when(scope.commands()).thenReturn(new Commands(List.of(new CommandStreamDeckAction(id, "Stored", onState)), CommandsType.allAtOnce));
        return scope;
    }

    @Test
    void actionsAreFoundByNameAndByPositionWhenTheyShareOne() {
        var actions = root(TemplateScope.EMPTY).getAction();
        assertEquals(Set.of("Toggle Mute", "Site (row 1, key 2)", "Site (row 2, key 1)"), actions.keySet());
        assertEquals(new ActionView("Toggle Mute", 2, "State 2"), actions.get("Toggle Mute"));
        assertEquals(new ActionView("Site", null, null), actions.get("Site (row 1, key 2)"));
    }

    @Test
    void theTargetIsOnInTheStateChosenForTheButton() {
        assertEquals(new TargetView("Toggle Mute", true, 2, "State 2"), root(pressing("a", 1)).getTarget());
        assertEquals(new TargetView("Toggle Mute", false, 2, "State 2"), root(pressing("a", 0)).getTarget());
        assertEquals(new TargetView("Stored", null, null, null), root(pressing("gone", 0)).getTarget());
        assertNull(root(TemplateScope.EMPTY).getTarget());
    }
}
