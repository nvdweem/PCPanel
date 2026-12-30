package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.Commands;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ActionClipboardTest {
    private static final ObjectMapper MAPPER = AppLikeMapper.build();
    private static final ControlReferences REFS = new ControlReferences(ControlReferencesTest.commandTypes());
    private static final String TYPED = "{\"_type\":\"keyboard.keystroke\",\"type\":\"TEXT\",\"text\":\"hunter2\"}";
    private static final String ON_DIAL = "{\"_type\":\"volume.focus-to-dial\",\"control\":2,\"mode\":\"replace\"}";

    private ActionClipboard clipboard;

    @BeforeEach
    void setUp() {
        clipboard = new ActionClipboard(MAPPER, REFS);
    }

    private static Commands actions(String... commands) {
        return MAPPER.readValue("{\"type\":\"sequential\",\"commands\":[" + String.join(",", commands) + "]}", Commands.class);
    }

    private static JsonNode first(Commands actions) {
        return MAPPER.valueToTree(actions).at("/commands/0");
    }

    @Test
    void nothingIsThereBeforeACopy() {
        assertEquals(List.of(), clipboard.read("a").getCommands());
    }

    @Test
    void whatIsCopiedComesBackWhole_asOftenAsAsked() {
        clipboard.copy("a", actions(ON_DIAL));
        clipboard.copy("a", actions(TYPED));

        for (var i = 0; i < 2; i++) {
            var read = clipboard.read("a");
            assertEquals(1, read.getCommands().size());
            assertEquals("hunter2", first(read).path("text").asString(""));
            assertEquals("sequential", read.getType().name());
        }
    }

    @Test
    void aControlIsKeptOnItsOwnDeviceOnly() {
        clipboard.copy("a", actions(ON_DIAL));

        assertEquals(-1, first(clipboard.read("b")).path("control").asInt(0));
        assertEquals(2, first(clipboard.read("a")).path("control").asInt(0));
    }
}
