package com.getpcpanel.profile.setup;

import java.util.List;

import com.getpcpanel.profile.setup.dto.SetupExportRequest;
import com.getpcpanel.profile.setup.dto.SetupPreview;
import com.getpcpanel.profile.setup.dto.ShareLinkDto;
import com.getpcpanel.profile.setup.dto.ShareRequest;
import com.getpcpanel.profile.setup.dto.StarterSetupDto;
import com.getpcpanel.rest.model.dto.ProfileDto;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** Setups: export a profile, preview and apply a shared one as a new profile, and the starter setups. */
@Path("/api/setups")
public class SetupResource {
    @Inject SetupService setups;

    @POST
    @Path("/{serial}/export")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response export(@PathParam("serial") String serial, SetupExportRequest request) {
        try {
            return Response.ok(setups.export(serial, request)).build();
        } catch (SetupException e) {
            return refused(e);
        }
    }

    @POST
    @Path("/{serial}/preview")
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(@PathParam("serial") String serial, String text) {
        try {
            return Response.ok(setups.preview(serial, text)).build();
        } catch (SetupException e) {
            return refused(e);
        }
    }

    @POST
    @Path("/{serial}/apply")
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.APPLICATION_JSON)
    public Response apply(@PathParam("serial") String serial, @QueryParam("confirmed") boolean confirmed, String text) {
        try {
            return Response.ok(ProfileDto.from(setups.apply(serial, text, confirmed))).build();
        } catch (SetupException e) {
            return refused(e);
        }
    }

    @POST
    @Path("/share-link")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public ShareLinkDto shareLink(ShareRequest request) {
        return DiscussionLinks.share(request.title(), request.description(), request.json());
    }

    @GET
    @Path("/browse-link")
    @Produces(MediaType.APPLICATION_JSON)
    public ShareLinkDto browseLink() {
        return new ShareLinkDto(DiscussionLinks.browse(), true);
    }

    @GET
    @Path("/starters")
    @Produces(MediaType.APPLICATION_JSON)
    public List<StarterSetupDto> starters(@QueryParam("serial") String serial) {
        return setups.starters(serial);
    }

    @GET
    @Path("/starters/{id}")
    @Produces(MediaType.TEXT_PLAIN)
    public String starter(@PathParam("id") String id) {
        return setups.starter(id).orElseThrow(() -> new NotFoundException("No starter setup " + id));
    }

    private static Response refused(SetupException e) {
        return Response.status(Response.Status.BAD_REQUEST).type(MediaType.TEXT_PLAIN).entity(e.getMessage()).build();
    }
}
