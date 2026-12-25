package com.getpcpanel.integration.streamdeck.rest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.streamdeck.StreamDeckService;
import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto.StreamDeckActionDto;
import com.getpcpanel.util.image.ArgbImage;

import dev.niels.streamdeck.StreamDeckAction;
import jakarta.ws.rs.NotFoundException;

class StreamDeckResourceTest {
    @Test
    void aPictureIsServedAsPngAndMissingWithoutOne() {
        var resource = new StreamDeckResource();
        resource.streamDeck = mock(StreamDeckService.class);
        when(resource.streamDeck.picture("a")).thenReturn(Optional.of(new ArgbImage(1, 1, new int[] { 0xFF00FF00 })));
        when(resource.streamDeck.picture("gone")).thenReturn(Optional.empty());
        assertArrayEquals(new byte[] { (byte) 0x89, 'P', 'N', 'G' }, Arrays.copyOf(resource.picture("a"), 4));
        assertThrows(NotFoundException.class, () -> resource.picture("gone"));
    }

    @Test
    void anActionIsNamedByItsTitleElseByItsKind() {
        assertEquals(new StreamDeckActionDto("a", "Mic uit", "", "row 1, key 2", List.of("Off", "State 2"), 1), StreamDeckResource.toDto(new StreamDeckAction("a", "Mic\nuit", "Toggle Mute", "", 0, 1, 1, List.of("Off", ""))));
        assertEquals(new StreamDeckActionDto("b", "Toggle Mute", "", "row 2, key 1", List.of(), 0), StreamDeckResource.toDto(new StreamDeckAction("b", " ", "Toggle Mute", "", 1, 0, 0, List.of(""))));
    }
}
