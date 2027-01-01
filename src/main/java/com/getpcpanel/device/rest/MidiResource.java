package com.getpcpanel.device.rest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.DeviceProviderRegistry;
import com.getpcpanel.device.provider.midi.MidiLearnService;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry.TemplateInfo;
import com.getpcpanel.profile.setup.DiscussionLinks;
import com.getpcpanel.profile.setup.dto.ShareLinkDto;
import com.getpcpanel.device.provider.midi.virtual.VirtualFunctions;
import com.getpcpanel.device.provider.midi.virtual.VirtualInput;
import com.getpcpanel.rest.model.dto.AddMidiDeviceDto;
import com.getpcpanel.profile.setup.SetupService;
import com.getpcpanel.rest.EventBroadcaster;
import com.getpcpanel.rest.model.dto.AddVirtualDeviceDto;
import com.getpcpanel.rest.model.dto.LearnedSourceDto;
import com.getpcpanel.rest.model.dto.MidiDeviceDto;
import com.getpcpanel.rest.model.dto.MidiDeviceStatusDto;
import com.getpcpanel.rest.model.dto.MidiSwitchDto;
import com.getpcpanel.rest.model.dto.MidiTemplateInfoDto;
import com.getpcpanel.rest.model.dto.SetMidiTemplateDto;
import com.getpcpanel.rest.model.dto.VirtualDeviceDto;
import com.getpcpanel.rest.model.dto.VirtualFunctionDto;
import com.getpcpanel.rest.model.dto.VirtualInputDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import one.util.streamex.EntryStream;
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
    @Inject MidiLearnService learn;
    @Inject SetupService setups;
    @Inject EventBroadcaster broadcaster;
    @Inject VirtualInput virtualInput;
    @Inject VirtualFunctions virtualFunctions;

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
        var templateId = body == null ? null : body.templateId();
        if (templateId != null && templates.find(templateId).isEmpty()) {
            return refused(new IllegalArgumentException("No MIDI template " + templateId));
        }
        try {
            if (templateId == null) {
                templateId = midi().newTemplate(id); // every device has a template: none chosen is a new, empty one
            } else {
                midi().setTemplate(id, templateId);
            }
        } catch (IllegalArgumentException e) {
            throw new NotFoundException(e.getMessage());
        }
        return Response.ok(templates.info(templateId).map(MidiResource::dto).orElseThrow()).build();
    }

    /** Adds a MIDI device with its template (a new, empty one when none is named) and opens it. */
    @POST
    @Path("/devices/{id}/add")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response addDevice(@PathParam("id") String id, AddMidiDeviceDto body) {
        try {
            var templateId = midi().add(id, body == null ? null : body.templateId());
            return Response.ok(templates.info(templateId).map(MidiResource::dto).orElseThrow()).build();
        } catch (IllegalArgumentException e) {
            return refused(e);
        }
    }

    /** Adds a virtual device, used with the mouse, on a template (a new, empty one when none is named), with a starter setup's actions when one is named. */
    @POST
    @Path("/virtual")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response addVirtual(AddVirtualDeviceDto body) {
        if (body != null && body.setupId() != null && setups.starter(body.setupId()).isEmpty()) {
            return refused(new IllegalArgumentException("No starter setup " + body.setupId()));
        }
        try {
            var id = midi().addVirtual(body == null ? null : body.name(), body == null ? null : body.templateId());
            if (body != null && body.setupId() != null) {
                setups.startWith(id, body.setupId());
                broadcaster.resend(id);
            }
            return Response.ok(new VirtualDeviceDto(id, midi().templateIdOf(id))).build();
        } catch (IllegalArgumentException e) {
            return refused(e);
        }
    }

    /** Puts a virtual device in another function, as its button for it does. */
    @PUT
    @Path("/virtual/{id}/function")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response virtualFunction(@PathParam("id") String id, VirtualFunctionDto body) {
        try {
            virtualFunctions.show(id, body == null || body.function() == null ? TemplateControl.NORMAL : body.function());
            return Response.noContent().build();
        } catch (IllegalArgumentException e) {
            return refused(e);
        }
    }

    /** What the mouse does on a virtual device. */
    @POST
    @Path("/virtual/{id}/input")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response useVirtual(@PathParam("id") String id, VirtualInputDto body) {
        if (body == null || body.kind() == null) {
            return refused(new IllegalArgumentException("Nothing to do"));
        }
        try {
            virtualInput.use(id, body);
            return Response.noContent().build();
        } catch (IllegalArgumentException e) {
            return refused(e);
        }
    }

    /** Removes a MIDI device and its actions; the template stays. */
    @DELETE
    @Path("/devices/{id}")
    public Response removeDevice(@PathParam("id") String id) {
        midi().remove(id);
        return Response.noContent().build();
    }

    /** Lets go of a MIDI device so another program can use it, or connects it again. */
    @PUT
    @Path("/devices/{id}/connected")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response setConnected(@PathParam("id") String id, MidiSwitchDto body) {
        try {
            midi().setConnected(id, body != null && body.on());
        } catch (IllegalArgumentException e) {
            throw new NotFoundException(e.getMessage());
        }
        return Response.noContent().build();
    }

    /** Closes a MIDI device and opens it again; 409 when it doesn't open. */
    @POST
    @Path("/devices/{id}/reconnect")
    public Response reconnect(@PathParam("id") String id) {
        try {
            return midi().reconnect(id) ? Response.noContent().build() : Response.status(Response.Status.CONFLICT).build();
        } catch (IllegalArgumentException e) {
            throw new NotFoundException(e.getMessage());
        }
    }

    /** Has a meter that lights one LED at a time show one steady light, or a bar. */
    @PUT
    @Path("/devices/{id}/meters/{control}/one-light")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response setOneLight(@PathParam("id") String id, @PathParam("control") String control, MidiSwitchDto body) {
        try {
            midi().setOneLight(id, control, body != null && body.on());
        } catch (IllegalArgumentException e) {
            throw new NotFoundException(e.getMessage());
        }
        return Response.noContent().build();
    }

    /** Every added MIDI device's template and connection choice, by device id. */
    @GET
    @Path("/status")
    public Map<String, MidiDeviceStatusDto> statuses() {
        return EntryStream.of(midi().statuses()).mapValues(s -> new MidiDeviceStatusDto(s.templateId(), s.disconnected(), s.oneLight())).toCustomMap(LinkedHashMap::new);
    }

    /** The names of the devices that run template {@code id}. */
    @GET
    @Path("/templates/{id}/devices")
    public List<String> devicesUsing(@PathParam("id") String id) {
        return midiIfPresent().map(m -> m.devicesUsing(id)).orElse(List.of());
    }

    @GET
    @Path("/templates/{id}")
    @Produces(MediaType.TEXT_PLAIN)
    public String getTemplate(@PathParam("id") String id) {
        return templates.find(id).map(MidiTemplate::write).orElseThrow(() -> new NotFoundException("No template " + id));
    }

    /** Saves a template as the user's (under the id it holds); devices running it reopen on the saved version. */
    @PUT
    @Path("/templates")
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.APPLICATION_JSON)
    public Response saveTemplate(@QueryParam("rename") @Nullable List<String> renames, String json) {
        try {
            checkSize(json);
            var next = MidiTemplate.read(json);
            var before = templates.find(next.id()).orElse(null);
            var saved = templates.saveUser(next);
            var moved = new LinkedHashMap<String, String>();
            if (renames != null) {
                renames.stream().map(r -> r.split(":", 2)).filter(p -> p.length == 2 && !p[0].isBlank() && !p[1].isBlank())
                       .forEach(p -> moved.put(p[0], p[1]));
            }
            midiIfPresent().ifPresent(midi -> {
                midi.renameControls(saved.id(), moved);
                if (before != null) {
                    midi.dropActionsWithoutSlot(saved.id(), before, saved, moved);
                }
                midi.templatesChanged();
            });
            return Response.ok(templates.info(saved.id()).map(MidiResource::dto).orElseThrow()).build();
        } catch (IllegalArgumentException e) {
            return refused(e);
        }
    }

    @DELETE
    @Path("/templates/{id}")
    public Response deleteTemplate(@PathParam("id") String id) {
        templates.deleteUser(id);
        midiIfPresent().ifPresent(midi -> {
            midi.templateGone(id);
            midi.templatesChanged();
        });
        return Response.noContent().build();
    }

    /** Adds a shared template; one whose id is taken replaces yours with {@code replace}, else it is kept next to it. */
    @POST
    @Path("/templates/import")
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.APPLICATION_JSON)
    public Response importTemplate(@QueryParam("replace") boolean replace, String json) {
        try {
            var saved = templates.importUser(json, replace);
            if (replace) {
                midiIfPresent().ifPresent(MidiProvider::templatesChanged);
            }
            return Response.ok(templates.info(saved.id()).map(MidiResource::dto).orElseThrow()).build();
        } catch (IllegalArgumentException e) {
            return refused(e);
        }
    }

    @POST
    @Path("/templates/{id}/share-link")
    @Produces(MediaType.APPLICATION_JSON)
    public ShareLinkDto shareTemplate(@PathParam("id") String id) {
        var template = templates.find(id).orElseThrow(() -> new NotFoundException("No template " + id));
        return DiscussionLinks.share(template.name(), template.description(), template.write());
    }

    @POST
    @Path("/devices/{id}/learn")
    public Response startLearning(@PathParam("id") String id) {
        return learn.start(id) ? Response.noContent().build() : Response.status(Response.Status.NOT_FOUND).build();
    }

    @GET
    @Path("/devices/{id}/learn")
    @Produces(MediaType.APPLICATION_JSON)
    public List<LearnedSourceDto> learned(@PathParam("id") String id) {
        return learn.poll(id).orElseThrow(() -> new NotFoundException("Not learning from " + id));
    }

    @DELETE
    @Path("/devices/{id}/learn")
    public Response stopLearning(@PathParam("id") String id) {
        learn.stop(id);
        return Response.noContent().build();
    }

    /**
     * Shows a sample on control {@code control}'s outputs as {@code json} (a template being built) describes them. 204 when
     * sent, 409 when the device can't receive.
     */
    @POST
    @Path("/devices/{id}/test-output")
    @Consumes(MediaType.TEXT_PLAIN)
    public Response testOutput(@PathParam("id") String id, @QueryParam("control") String control, String json) {
        try {
            checkSize(json);
            var target = StreamEx.of(MidiTemplate.read(json).controls()).findFirst(c -> c.id().equals(control))
                                 .orElseThrow(() -> new IllegalArgumentException("No control " + control));
            if (!midi().isOpen(id)) {
                throw new NotFoundException("No MIDI device " + id);
            }
            return midi().testOutput(id, target) ? Response.noContent().build() : Response.status(Response.Status.CONFLICT).build();
        } catch (IllegalArgumentException e) {
            return refused(e);
        }
    }

    @POST
    @Path("/rescan")
    public Response rescan() {
        midi().rescan();
        return Response.noContent().build();
    }

    private Optional<MidiProvider> midiIfPresent() {
        return registry.find(MidiProvider.PROVIDER_ID, MidiProvider.class);
    }

    private static void checkSize(String json) {
        if (json == null || json.length() > MidiTemplateRegistry.MAX_IMPORT) {
            throw new IllegalArgumentException("This template is too large");
        }
    }

    private static Response refused(IllegalArgumentException e) {
        return Response.status(Response.Status.BAD_REQUEST).type(MediaType.TEXT_PLAIN).entity(String.valueOf(e.getMessage())).build();
    }

    private static MidiTemplateInfoDto dto(TemplateInfo info) {
        return new MidiTemplateInfoDto(info.id(), info.name(), info.author(), info.builtIn(), info.forScreen());
    }
}
