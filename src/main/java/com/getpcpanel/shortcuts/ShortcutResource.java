package com.getpcpanel.shortcuts;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.VirtualDevices;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.shortcuts.dto.ShortcutRecordingDto;
import com.getpcpanel.shortcuts.dto.ShortcutsDto;
import com.getpcpanel.shortcuts.dto.VirtualDeviceShortcutDto;
import com.getpcpanel.shortcuts.dto.VirtualDeviceShortcutUpdateDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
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
    @Inject SaveService save;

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

    /** The shortcut that shows a virtual device on the screen. */
    @GET
    @Path("/virtual-device/{serial}")
    public VirtualDeviceShortcutDto virtualDevice(@PathParam("serial") String serial) {
        checkVirtual(serial);
        return VirtualDeviceShortcuts.of(save.get(), serial);
    }

    @PUT
    @Path("/virtual-device/{serial}")
    public VirtualDeviceShortcutDto virtualDevice(@PathParam("serial") String serial, VirtualDeviceShortcutUpdateDto request) {
        checkVirtual(serial);
        if (request == null || StringUtils.isBlank(request.keys())) {
            VirtualDeviceShortcuts.remove(save.get(), serial);
        } else {
            VirtualDeviceShortcuts.set(save.get(), serial, request.keys(), request.show());
        }
        save.save();
        return VirtualDeviceShortcuts.of(save.get(), serial);
    }

    private void checkVirtual(String serial) {
        if (!VirtualDevices.isVirtual(serial) || !save.get().getDevices().containsKey(serial)) {
            throw new NotFoundException("No such virtual device");
        }
    }
}
