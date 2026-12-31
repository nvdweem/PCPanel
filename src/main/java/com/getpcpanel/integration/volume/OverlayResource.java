package com.getpcpanel.integration.volume;

import java.util.Arrays;
import java.util.List;

import com.getpcpanel.integration.volume.overlay.Overlay;
import com.getpcpanel.integration.volume.overlay.OverlayPreviewRenderer;
import com.getpcpanel.profile.Save;
import com.getpcpanel.rest.model.dto.SettingsDto;
import com.getpcpanel.util.os.SystemTheme;

import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import lombok.extern.log4j.Log4j2;

@Log4j2
@Path("/api/overlay")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class OverlayResource {
    @Inject Overlay overlay;

    @GET
    public Response testOverlay() {
        overlay.show(0);
        return Response.ok().build();
    }

    /** The font families the overlay can draw with, so its font picker only offers valid ones. */
    @GET
    @Path("/fonts")
    public List<String> fonts() {
        try {
            return OverlayPreviewRenderer.fontFamilies();
        } catch (Throwable t) {
            log.warn("Could not enumerate fonts", t);
            return List.of();
        }
    }

    /**
     * The real overlay rendered to a PNG using the posted (possibly unsaved) settings, so the settings
     * page can show a pixel-identical live preview instead of a hand-maintained CSS mock. 204 when
     * it can't be drawn. The body is the same SettingsDto the settings form edits,
     * {@code scale} the pixels the browser has for each of the page's.
     */
    @POST
    @Path("/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces("image/png")
    public Response preview(@QueryParam("scale") @DefaultValue("1") float scale, SettingsDto settings) {
        var save = new Save();
        settings.applyTo(save);
        var png = OverlayPreviewRenderer.renderPng(save, 65, "Microsoft Edge", scale);
        if (png == null) {
            return Response.noContent().build();
        }
        return Response.ok(png).header("Cache-Control", "no-store").build();
    }

    /** Who can draw the overlay here: PCPanel, by its settings, and the desktop, in a look and place of its own; and whether the system is dark now. */
    @GET
    @Path("/look")
    public OverlayLook look() {
        return new OverlayLook(overlay.canDraw(), overlay.desktopCanDraw(), SystemTheme.isDark());
    }

    @POST
    public Response showOverlay(OverlayDto params) {
        overlay.show(params.value());
        return Response.ok().build();
    }

    @RegisterForReflection
    public record OverlayLook(boolean pcpanel, boolean desktop, boolean systemDark) {
    }

    @RegisterForReflection
    public record OverlayDto(int value, String icon) {
    }
}
