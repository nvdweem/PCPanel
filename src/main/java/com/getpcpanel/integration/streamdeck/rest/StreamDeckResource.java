package com.getpcpanel.integration.streamdeck.rest;

import java.util.Comparator;

import com.getpcpanel.integration.streamdeck.StreamDeckNames;
import com.getpcpanel.integration.streamdeck.StreamDeckService;
import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto;
import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto.StreamDeckActionDto;
import com.getpcpanel.util.image.PngEncoder;

import dev.niels.streamdeck.StreamDeckAction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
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

    /** What the action's key shows in Stream Deck. */
    @GET
    @Path("/picture/{id}")
    @Produces("image/png")
    public byte[] picture(@PathParam("id") String id) {
        return streamDeck.picture(id).map(PngEncoder::encode).orElseThrow(NotFoundException::new);
    }

    static StreamDeckActionDto toDto(StreamDeckAction action) {
        return new StreamDeckActionDto(action.id(), StreamDeckNames.name(action), action.description(), StreamDeckNames.position(action), StreamDeckNames.states(action), action.state());
    }
}
