package com.getpcpanel.integration.streamdeck.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto.StreamDeckActionDto;

import dev.niels.streamdeck.StreamDeckAction;

class StreamDeckResourceTest {
    @Test
    void anActionIsNamedByItsTitleElseByItsKind() {
        assertEquals(new StreamDeckActionDto("a", "Mic uit", "row 1, key 2"), StreamDeckResource.toDto(new StreamDeckAction("a", "Mic\nuit", "Toggle Mute", 0, 1)));
        assertEquals(new StreamDeckActionDto("b", "Toggle Mute", "row 2, key 1"), StreamDeckResource.toDto(new StreamDeckAction("b", " ", "Toggle Mute", 1, 0)));
    }
}
