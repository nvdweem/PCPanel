package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.getpcpanel.platform.process.KwinPanels.Taken;

import tools.jackson.databind.json.JsonMapper;

class KwinPanelsTest {
    @Test
    void readsWhatPanelsTakeOfTheScreen() {
        var told = told("""
                [{"name": "DP-1", "left": 0, "top": 0, "right": 0, "bottom": 0.0775}, {"name": "DP-2", "left": 0.1, "top": 0.2, "right": 0.3, "bottom": 0}]""");
        assertEquals(Optional.of(new Taken(0, 0, 0, 0.0775)), KwinPanels.read(told, "DP-1"));
        assertEquals(Optional.of(new Taken(0.1, 0.2, 0.3, 0)), KwinPanels.read(told, "DP-2"));
        assertEquals(Optional.empty(), KwinPanels.read(told, "eDP-1"));
    }

    @Test
    void knowsNothingWithoutAnAnswerOrScreens() {
        assertEquals(Optional.empty(), KwinPanels.read(new KwinFeed.Told(null, "timed out"), "DP-1"));
        assertEquals(Optional.empty(), KwinPanels.read(told("[]"), "DP-1"));
    }

    private static KwinFeed.Told told(String json) {
        return new KwinFeed.Told(JsonMapper.builderWithJackson2Defaults().build().readTree(json), "");
    }
}
