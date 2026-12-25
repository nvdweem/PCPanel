package com.getpcpanel.integration.streamdeck.rest.dto;

import java.util.List;

import com.getpcpanel.integration.streamdeck.StreamDeckState;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** The MCP Deck for the action editor; {@code actions} is empty unless {@code state} is {@code ready}. */
@RegisterForReflection(targets = {
        StreamDeckDto.class,
        StreamDeckDto.StreamDeckActionDto.class, StreamDeckDto.StreamDeckActionDto[].class })
public record StreamDeckDto(StreamDeckState state, List<StreamDeckActionDto> actions) {
    /**
     * @param name     the title the user gave the action, else what its plugin calls it
     * @param description what its plugin says this kind of action does; may be empty
     * @param position where it is on the deck, as deck actions often share a name
     * @param states   a name for each of its states; empty for an action with a single one
     * @param state    the state it is in now, an index into {@code states}
     */
    public record StreamDeckActionDto(String id, String name, String description, String position, List<String> states, int state) {
    }
}
