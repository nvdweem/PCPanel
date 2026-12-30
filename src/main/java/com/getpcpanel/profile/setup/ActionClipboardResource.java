package com.getpcpanel.profile.setup;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.profile.setup.dto.CopyActionsRequest;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/** The actions last copied in the UI, to paste elsewhere. */
@Path("/api/action-clipboard")
public class ActionClipboardResource {
    @Inject SetupService setups;

    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    public void copy(CopyActionsRequest request) {
        setups.clipboard().copy(request.serial(), request.actions());
    }

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Commands read(@QueryParam("serial") String serial) {
        return setups.clipboard().read(serial);
    }
}
