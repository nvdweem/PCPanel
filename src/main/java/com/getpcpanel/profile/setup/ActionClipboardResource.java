package com.getpcpanel.profile.setup;

import com.getpcpanel.profile.setup.dto.CopiedActions;
import com.getpcpanel.profile.setup.dto.CopyActionsRequest;
import com.getpcpanel.profile.setup.dto.PasteActionsRequest;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** Copying and pasting actions through the system's clipboard; the page puts the text there and reads it. */
@Path("/api/action-clipboard")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class ActionClipboardResource {
    @Inject SetupService setups;

    @POST
    @Path("/copy")
    public CopiedActions copy(CopyActionsRequest request) {
        return new CopiedActions(setups.clipboard().copy(request.serial(), request.actions()));
    }

    @POST
    @Path("/paste")
    public Response paste(PasteActionsRequest request) {
        try {
            return Response.ok(setups.clipboard().paste(request.serial(), request.text())).build();
        } catch (SetupException e) {
            return Response.status(Response.Status.BAD_REQUEST).type(MediaType.TEXT_PLAIN).entity(e.getMessage()).build();
        }
    }
}
