package com.getpcpanel.profile.setup;

import com.getpcpanel.profile.setup.dto.CopiedLook;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/** What was last copied of what a control shows, in memory for every window of the UI, apart from the copied actions. */
@Path("/api/look-clipboard")
@ApplicationScoped
public class LookClipboardResource {
    private volatile CopiedLook copied = CopiedLook.NONE;

    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    public void copy(CopiedLook look) {
        copied = look;
    }

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public CopiedLook read() {
        return copied;
    }
}
