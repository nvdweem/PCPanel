package com.getpcpanel.integration.streamdeck.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto.StreamDeckActionDto;

import dev.niels.streamdeck.StreamDeckAction;

class StreamDeckResourceTest {
    @Test
    void anActionIsNamedByItsTitleElseByItsKind() {
        assertEquals(new StreamDeckActionDto("a", "Mic uit", "", "row 1, key 2", List.of("Off", "State 2"), 1), StreamDeckResource.toDto(new StreamDeckAction("a", "Mic\nuit", "Toggle Mute", "", 0, 1, 1, List.of("Off", ""))));
        assertEquals(new StreamDeckActionDto("b", "Toggle Mute", "", "row 2, key 1", List.of(), 0), StreamDeckResource.toDto(new StreamDeckAction("b", " ", "Toggle Mute", "", 1, 0, 0, List.of(""))));
    }
}
