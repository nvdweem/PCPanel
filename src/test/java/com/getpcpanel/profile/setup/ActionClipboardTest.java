package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void theTextLacksThePasswordAndPastingItHere_givesItBack() {
        var text = clipboard.copy("a", actions(TYPED));
        assertFalse(text.contains("hunter2"), text);

        var pasted = clipboard.paste("a", text.replace("\n", "\r\n"));

        assertEquals("hunter2", first(pasted.actions()).path("text").asString(""));
        assertEquals("sequential", pasted.actions().getType().name());
        assertEquals(List.of(), pasted.runs());
        assertFalse(pasted.incomplete());
    }

    @Test
    void anEarlierCopyIsStillWhole() {
        var text = clipboard.copy("a", actions(TYPED));
        clipboard.copy("a", actions(ON_DIAL));

        assertEquals("hunter2", first(clipboard.paste("a", text).actions()).path("text").asString(""));
    }

    @Test
    void withoutCopiedActionsOnTheClipboardTheLastOnesCopiedCount() {
        assertThrows(SetupException.class, () -> clipboard.paste("a", null));
        clipboard.copy("a", actions(TYPED));

        assertEquals("hunter2", first(clipboard.paste("a", null).actions()).path("text").asString(""));
        assertEquals("hunter2", first(clipboard.paste("a", "https://example.com").actions()).path("text").asString(""));
    }

    @Test
    void aControlIsKeptOnItsOwnDeviceOnly() {
        var text = clipboard.copy("a", actions(ON_DIAL));

        assertEquals(2, first(clipboard.paste("a", text).actions()).path("control").asInt(0));
        assertEquals(-1, first(clipboard.paste("b", text).actions()).path("control").asInt(0));
    }

    @Test
    void textFromElsewhereNamesWhatItRunsAndMissesThePassword() {
        var text = new ActionClipboard(MAPPER, REFS).copy("a", actions(TYPED, "{\"_type\":\"program.run\",\"command\":\"backup.sh\"}"));

        var pasted = clipboard.paste("a", text);

        assertTrue(pasted.incomplete());
        assertEquals(2, pasted.actions().getCommands().size());
        assertTrue(pasted.runs().contains("runs backup.sh"), pasted.runs().toString());
    }

    @Test
    void anEditedCopyCountsAsTextFromElsewhere() {
        var text = clipboard.copy("a", actions("{\"_type\":\"program.run\",\"command\":\"backup.sh\"}"));

        var pasted = clipboard.paste("a", text.replace("backup.sh", "other.sh"));

        assertEquals(List.of("runs other.sh"), pasted.runs());
    }

    @Test
    void anUnknownActionIsRefused() {
        assertThrows(SetupException.class,
                () -> clipboard.paste("a", "{\"pcpanelActions\":1,\"actions\":{\"commands\":[{\"_type\":\"java.lang.Runtime\"}]}}"));
        assertThrows(SetupException.class, () -> clipboard.paste("a", "{\"pcpanelActions\":2}"));
    }
}
