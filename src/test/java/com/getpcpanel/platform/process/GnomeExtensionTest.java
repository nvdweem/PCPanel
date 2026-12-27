package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class GnomeExtensionTest {
    private static final String US = "'" + GnomeExtension.UUID + "'";

    @Test
    void keepsTheOtherExtensions() throws Exception {
        assertEquals("['a@b', 'c@d', " + US + "]", GnomeExtension.listWith("['a@b', 'c@d']", true));
        assertEquals("[" + US + "]", GnomeExtension.listWith("@as []", true));
        assertEquals("['a@b']", GnomeExtension.listWith("['a@b', " + US + "]", false));
        assertEquals("@as []", GnomeExtension.listWith("[" + US + "]", false));
    }

    @Test
    void leavesAListThatIsRightAlone() throws Exception {
        assertNull(GnomeExtension.listWith("[" + US + "]", true));
        assertNull(GnomeExtension.listWith("@as []", false));
    }

    @Test
    void refusesAListItCannotRead() {
        assertThrows(IOException.class, () -> GnomeExtension.listWith("", true));
        assertThrows(IOException.class, () -> GnomeExtension.listWith("[\"it's\", 'a']", true));
    }

    @Test
    void theExtensionNamesTheSameVersionsAndBusNames() throws Exception {
        var metadata = new ObjectMapper().readTree(GnomeExtension.metadata());
        assertEquals(GnomeExtension.UUID, metadata.path("uuid").asText());
        assertEquals(IntStream.rangeClosed(GnomeExtension.OLDEST, GnomeExtension.NEWEST).mapToObj(Integer::toString).toList(),
                metadata.path("shell-version").valueStream().map(v -> v.asText()).toList());
        for (var name : List.of(GnomeFocusedWindow.BUS_NAME, GnomeFocusedWindow.PATH, GnomeFocusedWindow.CLIENT_NAME)) {
            assertTrue(GnomeExtension.script().contains("'" + name + "'"), name);
        }
    }

    @Test
    void readsTheWindowInFront() {
        assertEquals(new GnomeFocus.GnomeWindow(42, "firefox", null), GnomeFocus.read(List.of("42", "firefox", "")).window());
        assertEquals(new GnomeFocus.GnomeWindow(42, "steam_app_1", "Deadlock"), GnomeFocus.read(List.of("42", "steam_app_1", "Deadlock")).window());
        var nothing = GnomeFocus.read(List.of());
        assertTrue(nothing.answered());
        assertNull(nothing.window());
        assertFalse(new GnomeFocus.Answer(false, null, "").answered());
    }
}
