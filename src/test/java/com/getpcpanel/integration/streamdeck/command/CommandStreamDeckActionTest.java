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
        var json = mapper.writeValueAsString(new CommandStreamDeckAction("a", "Mic uit", 0));
        var command = assertInstanceOf(CommandStreamDeckAction.class, mapper.readValue(json, Command.class));
        assertEquals("a", command.getActionId());
        assertEquals(0, command.getOnState());
        assertEquals("Mic uit", command.buildLabel());
    }

    @Test
    void withoutAChosenActionItIsNamedAfterItsKind() {
        assertEquals("Stream Deck action", new CommandStreamDeckAction(null, null, null).buildLabel());
        assertEquals(1, new CommandStreamDeckAction(null, null, null).getOnState());
    }
}
