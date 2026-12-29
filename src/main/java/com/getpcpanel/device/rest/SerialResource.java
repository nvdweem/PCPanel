package com.getpcpanel.device.rest;

import java.util.List;

import com.getpcpanel.device.provider.DeviceProviderRegistry;
import com.getpcpanel.device.provider.deej.DeejSerialProvider;
import com.getpcpanel.device.provider.maple.MapleSerialProvider;
import com.getpcpanel.rest.model.dto.AddDeejDeviceDto;
import com.getpcpanel.rest.model.dto.AddMapleDeviceDto;
import com.getpcpanel.rest.model.dto.SerialPortDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import one.util.streamex.StreamEx;

/**
 * REST surface for serial devices: list available ports, and add or remove a Deej device (by port and baud)
 * or a PCPanel Maple (by port). Wired to the {@link DeejSerialProvider} and {@link MapleSerialProvider} through
 * the {@link DeviceProviderRegistry}.
 */
@Path("/api/serial")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class SerialResource {
    @Inject DeviceProviderRegistry registry;

    private DeejSerialProvider deej() {
        return registry.find(DeejSerialProvider.PROVIDER_ID, DeejSerialProvider.class)
                       .orElseThrow(() -> new ServiceUnavailableException("Deej provider is not available"));
    }

    private MapleSerialProvider maple() {
        return registry.find(MapleSerialProvider.PROVIDER_ID, MapleSerialProvider.class)
                       .orElseThrow(() -> new ServiceUnavailableException("PCPanel Maple provider is not available"));
    }

    @GET
    @Path("/ports")
    public List<SerialPortDto> listPorts() {
        return StreamEx.of(deej().listPorts())
                       .map(p -> new SerialPortDto(p.port(), p.description()))
                       .toList();
    }

    /** A port is only opened by a name the port list offers, so no request names a file or pipe of its own. */
    private void requireListed(String port) {
        if (listPorts().stream().noneMatch(p -> p.port().equals(port))) {
            throw new BadRequestException("Not a serial port of this computer: " + port);
        }
    }

    @POST
    @Path("/deej")
    public Response addDeej(AddDeejDeviceDto request) {
        requireListed(request.port());
        var id = deej().addManual(request.port(), request.baud(), request.noiseReduction(), request.name());
        return Response.ok(id).build();
    }

    @DELETE
    @Path("/deej/{id}")
    public Response removeDeej(@PathParam("id") String id) {
        deej().removeManual(id);
        return Response.noContent().build();
    }

    @POST
    @Path("/maple")
    public Response addMaple(AddMapleDeviceDto request) {
        requireListed(request.port());
        var id = maple().addManual(request.port(), request.name());
        return Response.ok(id).build();
    }

    @DELETE
    @Path("/maple/{id}")
    public Response removeMaple(@PathParam("id") String id) {
        maple().removeManual(id);
        return Response.noContent().build();
    }
}
