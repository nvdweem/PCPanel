package com.getpcpanel.shortcuts;

import com.getpcpanel.shortcuts.dto.ShortcutRecordingDto;
import com.getpcpanel.shortcuts.dto.ShortcutsDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** How the global shortcuts stand with the system; the shortcuts themselves are part of the settings. */
@Path("/api/shortcuts")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ShortcutResource {
    @Inject GlobalShortcutService shortcuts;

    @GET
    public ShortcutsDto get() {
        return shortcuts.states();
    }

    /** Has the desktop ask the user about the shortcuts. */
    @POST
    @Path("/allow")
    public Response allow() {
        shortcuts.ask();
        return Response.ok().build();
    }

    /** Whether keys are being recorded, during which no shortcut works. */
    @PUT
    @Path("/recording")
    public Response recording(ShortcutRecordingDto request) {
        shortcuts.recording(request.recording());
        return Response.ok().build();
    }
}
