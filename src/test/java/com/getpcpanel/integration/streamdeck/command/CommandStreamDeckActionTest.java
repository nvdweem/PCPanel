package com.getpcpanel.integration.streamdeck.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.command.Command;

class CommandStreamDeckActionTest {
    @Test
    void theChosenActionRoundTrips() throws Exception {
        var mapper = AppLikeMapper.build();
        var json = mapper.writeValueAsString(new CommandStreamDeckAction("a", "Mic uit"));
        var command = assertInstanceOf(CommandStreamDeckAction.class, mapper.readValue(json, Command.class));
        assertEquals("a", command.getActionId());
        assertEquals("Mic uit", command.buildLabel());
    }

    @Test
    void withoutAChosenActionItIsNamedAfterItsKind() {
        assertEquals("Stream Deck action", new CommandStreamDeckAction(null, null).buildLabel());
    }

    @Test
    void aSaveWithAnOnStateStillLoads() throws Exception {
        var json = "{\"_type\":\"streamdeck.action\",\"actionId\":\"a\",\"actionName\":\"Mic uit\",\"onState\":0}";
        assertInstanceOf(CommandStreamDeckAction.class, AppLikeMapper.build().readValue(json, Command.class));
    }
}
