package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;
import com.getpcpanel.platform.process.DesktopWindows.DesktopWindow;

class DesktopWindowsTest {
    @Test
    void readsWhatGnomeAnswersPerFourTexts() {
        assertEquals(List.of(new DesktopWindow(1, "firefox", null, false), new DesktopWindow(2, null, "(1) Chat", true)),
                DesktopWindows.readGnome(List.of("1", "firefox", "", "", "2", "", "(1) Chat", "attention")));
    }

    @Test
    void readsWhatKwinTells() throws Exception {
        assertEquals(List.of(new DesktopWindow(1, "firefox", null, false), new DesktopWindow(2, "chat", "(1) Chat", true)), DesktopWindows.readKwin(told("""
                [{"pid": 1, "windowClass": "firefox", "title": "", "attention": false}, {"pid": 2, "windowClass": "chat", "title": "(1) Chat", "attention": true}]""")));
        assertNull(DesktopWindows.readKwin(new KwinFeed.Told(null, "timed out")));
    }

    @Test
    void readsTheWindowInFrontThatKwinTells() throws Exception {
        assertEquals(new FocusAnswer.Window(42, "firefox", "News"), KwinFocus.read(told("{\"pid\": 42, \"windowClass\": \"firefox\", \"title\": \"News\"}")).window());
        assertNull(KwinFocus.read(told("{}")).window());
        assertFalse(KwinFocus.read(new KwinFeed.Told(null, "timed out")).answered());
    }

    private static KwinFeed.Told told(String json) throws Exception {
        return new KwinFeed.Told(JsonMapper.builderWithJackson2Defaults().build().readTree(json), "");
    }
}
