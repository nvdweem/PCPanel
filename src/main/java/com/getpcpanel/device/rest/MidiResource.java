package com.getpcpanel.device.rest;

import java.util.List;

import com.getpcpanel.device.provider.DeviceProviderRegistry;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry.TemplateInfo;
import com.getpcpanel.rest.model.dto.MidiDeviceDto;
import com.getpcpanel.rest.model.dto.MidiTemplateInfoDto;
import com.getpcpanel.rest.model.dto.SetMidiTemplateDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import one.util.streamex.StreamEx;

/**
 * REST surface for MIDI devices: the detected MIDI devices with the templates suggested for them, the installed
 * templates, the template a device runs from, and a rescan. MIDI devices are found automatically
 * ({@code DiscoveryMode.AUTO}). Wired to the {@link MidiProvider} through the {@link DeviceProviderRegistry}.
 */
@Path("/api/midi")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class MidiResource {
    @Inject DeviceProviderRegistry registry;
    @Inject MidiTemplateRegistry templates;

    private MidiProvider midi() {
        return registry.find(MidiProvider.PROVIDER_ID, MidiProvider.class)
                       .orElseThrow(() -> new ServiceUnavailableException("MIDI provider is not available"));
    }

    @GET
    @Path("/devices")
    public List<MidiDeviceDto> listDevices() {
        var midi = midi();
        return StreamEx.of(midi.detected())
                       .map(d -> new MidiDeviceDto(d.id(), d.name(), d.connected(), d.problem(), midi.templateIdOf(d.id()),
                               StreamEx.of(templates.suggestionsFor(d.name())).map(MidiResource::dto).toList()))
                       .toList();
    }

    @GET
    @Path("/templates")
    public List<MidiTemplateInfoDto> listTemplates() {
        return StreamEx.of(templates.infos()).map(MidiResource::dto).toList();
    }

    @PUT
    @Path("/devices/{id}/template")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response setTemplate(@PathParam("id") String id, SetMidiTemplateDto body) {
        try {
            midi().setTemplate(id, body == null ? null : body.templateId());
        } catch (IllegalArgumentException e) {
            throw new NotFoundException(e.getMessage());
        }
        return Response.noContent().build();
    }

    @POST
    @Path("/rescan")
    public Response rescan() {
        midi().rescan();
        return Response.noContent().build();
    }

    private static MidiTemplateInfoDto dto(TemplateInfo info) {
        return new MidiTemplateInfoDto(info.id(), info.name(), info.author(), info.builtIn());
    }
}
