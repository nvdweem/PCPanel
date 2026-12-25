package com.getpcpanel.integration.streamdeck.rest;

import java.util.Comparator;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.streamdeck.StreamDeckService;
import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto;
import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto.StreamDeckActionDto;

import dev.niels.streamdeck.StreamDeckAction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import one.util.streamex.StreamEx;

@Path("/api/streamdeck")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class StreamDeckResource {
    @Inject StreamDeckService streamDeck;

    /** What the action editor can choose from, or what to do first. */
    @GET
    public StreamDeckDto deck() {
        var deck = streamDeck.deck();
        return new StreamDeckDto(deck.state(), StreamEx.of(deck.actions())
                                                       .sorted(Comparator.comparingInt(StreamDeckAction::row).thenComparingInt(StreamDeckAction::column))
                                                       .map(StreamDeckResource::toDto)
                                                       .toList());
    }

    static StreamDeckActionDto toDto(StreamDeckAction action) {
        // A title is laid out for a key, so it may span lines.
        var name = StringUtils.defaultIfBlank(StringUtils.normalizeSpace(action.title()), action.typeName());
        return new StreamDeckActionDto(action.id(), name, "row " + (action.row() + 1) + ", key " + (action.column() + 1));
    }
}
