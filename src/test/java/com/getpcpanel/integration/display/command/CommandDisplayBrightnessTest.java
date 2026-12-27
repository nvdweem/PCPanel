package com.getpcpanel.integration.display.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;

class CommandDisplayBrightnessTest {
    @Test
    void roundTrips() throws Exception {
        var mapper = AppLikeMapper.build();
        var json = mapper.writeValueAsString(new CommandDisplayBrightness(List.of("Dell"), new DialCommandParams(true, 10, null)));
        var command = assertInstanceOf(CommandDisplayBrightness.class, mapper.readValue(json, Command.class));
        assertEquals(List.of("Dell"), command.getDisplays());
        assertEquals(new DialCommandParams(true, 10, null), command.getDialParams());
    }

    @Test
    void withoutChosenMonitorsItIsAllOfThem() throws Exception {
        var command = assertInstanceOf(CommandDisplayBrightness.class, AppLikeMapper.build().readValue("{\"_type\":\"display.brightness\"}", Command.class));
        assertEquals(List.of(), command.getDisplays());
    }
}
