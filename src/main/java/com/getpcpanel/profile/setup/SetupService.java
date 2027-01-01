package com.getpcpanel.profile.setup;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.curve.Curves;
import com.getpcpanel.commands.CommandModule;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.rest.DeviceResource;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.setup.dto.SetupExport;
import com.getpcpanel.profile.setup.dto.SetupExportRequest;
import com.getpcpanel.profile.setup.dto.SetupPreview;
import com.getpcpanel.profile.setup.dto.StarterSetupDto;

import io.quarkus.arc.All;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import lombok.extern.log4j.Log4j2;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Exports a device's profile as a setup, imports one as a new profile, and lists the setups that ship with the app. */
@Log4j2
@ApplicationScoped
public class SetupService {
    static final String STARTERS = "setups/";

    @Inject ObjectMapper mapper;
    @Inject @All List<CommandModule> modules;
    @Inject SaveService saveService;
    @Inject ISndCtrl sndCtrl;
    @Inject MidiTemplateRegistry templates;

    private volatile ControlReferences references;
    private ActionClipboard clipboard;

    /** The copied actions, kept while the app runs. */
    synchronized ActionClipboard clipboard() {
        if (clipboard == null) {
            clipboard = new ActionClipboard(mapper, references());
        }
        return clipboard;
    }

    private ControlReferences references() {
        if (references == null) {
            references = new ControlReferences(modules.stream().flatMap(m -> m.commandTypes().stream()).toList());
        }
        return references;
    }

    public SetupExport export(String serial, SetupExportRequest request) {
        return export(serial, request, false);
    }

    /** As {@link #export}, without what an agent never sees of an action. */
    public SetupExport exportForAgent(String serial, SetupExportRequest request) {
        return export(serial, request, true);
    }

    private SetupExport export(String serial, SetupExportRequest request, boolean hideSecrets) {
        var deviceSave = deviceSave(serial);
        var profile = deviceSave.getProfile(request.profile()).orElseThrow(() -> new NotFoundException("Profile not found: " + request.profile()));
        var names = new HashMap<String, String>();
        sndCtrl.devices().forEach(d -> names.put(d.id(), d.name()));
        var options = new SetupExporter.Options(StringUtils.defaultIfBlank(request.name(), profile.getName()), request.author(), request.description(),
                request.keepDiscord(), saveService.get().getCurves(), lines(deviceSave, profile, request.keepNotifications()), hideSecrets);
        return new SetupExporter(mapper, references()).export(descriptor(deviceSave), profile, options, names::get);
    }

    /**
     * The lines of each control's list that show on {@code profile}, those of every profile first; without {@code all}
     * only the conditions of the profile itself, which are part of how it works.
     */
    private static Map<String, List<NotificationAlert>> lines(DeviceSave deviceSave, Profile profile, boolean all) {
        var result = new LinkedHashMap<String, List<NotificationAlert>>();
        if (all && deviceSave.getNotifications() != null) {
            deviceSave.getNotifications().forEach((control, lines) -> result.computeIfAbsent(control, c -> new ArrayList<>()).addAll(lines));
        }
        profile.getNotifications().forEach((control, lines) ->
                result.computeIfAbsent(control, c -> new ArrayList<>()).addAll(lines.stream().filter(l -> all || !l.isNotification()).toList()));
        return result;
    }

    public SetupPreview preview(String serial, String text) {
        return importer().preview(descriptor(deviceSave(serial)), text);
    }

    private SetupImporter importer() {
        return new SetupImporter(mapper, references(), name -> sndCtrl.devices().stream().filter(d -> name.equals(d.name())).map(d -> d.id()).findFirst().orElse(null));
    }

    /** Adds the setup to the device as a new profile (never replacing one) in one save. */
    public Profile apply(String serial, String text, boolean confirmed) {
        var deviceSave = deviceSave(serial);
        var importer = importer();
        var descriptor = descriptor(deviceSave);
        var name = uniqueName(deviceSave, importer.preview(descriptor, text).name());
        var profile = importer.apply(descriptor, text, name, confirmed, DeviceResource.defaultLightingFor(deviceSave), this::addCurve);
        deviceSave.getProfiles().add(profile);
        saveService.save();
        log.info("Added profile {} to {} from a setup", name, serial);
        return profile;
    }

    /** Gives a device that was just added the actions of starter setup {@code id}, in the profile it starts with. */
    public void startWith(String serial, String id) {
        var text = starter(id).orElseThrow(() -> new NotFoundException("No starter setup " + id));
        var deviceSave = deviceSave(serial);
        var profile = deviceSave.ensureCurrentProfile(DeviceResource.defaultLightingFor(deviceSave));
        importer().applyTo(profile, descriptor(deviceSave), text, false, this::addCurve);
        saveService.save();
        log.info("{} starts with setup {}", serial, id);
    }

    /** Adds a setup's curve to the library under its id, or under a free one when the library has a different curve of that id. */
    private String addCurve(CurveDefinition curve) {
        var save = saveService.get();
        var library = new ArrayList<>(save.getCurves());
        var id = placeCurve(library, curve);
        if (library.size() != save.getCurves().size()) {
            save.setCurves(library);
        }
        return id;
    }

    /**
     * The id {@code curve} runs under in {@code library}: its own when the curve there (or the built-in of that id)
     * shapes alike, else the first free {@code <id>-<n>}, added to {@code library}. A built-in id is never added: a
     * library entry under it would retune every control using the built-in.
     */
    static String placeCurve(List<CurveDefinition> library, CurveDefinition curve) {
        var id = curve.id();
        for (var n = 2; ; n++) {
            var taken = id;
            var existing = library.stream().filter(c -> c.id().equals(taken)).findFirst()
                                  .or(() -> Curves.BUILT_INS.stream().filter(c -> c.id().equals(taken)).findFirst());
            if (existing.isEmpty()) {
                library.add(new CurveDefinition(id, curve.name(), curve.mode(), curve.amount(), curve.points()));
                return id;
            }
            if (sameCurve(existing.get(), curve)) {
                return id;
            }
            id = curve.id() + "-" + n;
        }
    }

    /** Whether two curves shape a control alike (their names aside). */
    static boolean sameCurve(CurveDefinition a, CurveDefinition b) {
        var pointsA = a.points() == null ? List.of() : a.points();
        var pointsB = b.points() == null ? List.of() : b.points();
        return a.mode() == b.mode() && a.amount() == b.amount() && pointsA.equals(pointsB);
    }

    /** The setups that ship with the app for this device, or for every device when {@code serial} is blank. */
    public List<StarterSetupDto> starters(String serial) {
        var target = StringUtils.isBlank(serial) ? null : SetupTarget.of(descriptor(deviceSave(serial)));
        var result = new ArrayList<StarterSetupDto>();
        for (var text : starterTexts()) {
            try {
                var tree = mapper.readTree(text);
                var starter = new StarterSetupDto(tree.path("id").asString("setup"), tree.path("name").asString("Setup"), tree.path("description").asString(null),
                        tree.path("target").asString(""));
                if (target == null || target.equals(starter.target())) {
                    result.add(starter);
                }
            } catch (JacksonException e) {
                log.warn("Unable to read a starter setup", e);
            }
        }
        return result;
    }

    /** The setups that ship with the app, then those the device templates carry, the latter's ids prefixed with their template's. */
    private List<String> starterTexts() {
        var texts = new ArrayList<String>();
        starterFiles().forEach(file -> starterText(file).ifPresent(texts::add));
        for (var template : templates.all()) {
            if (template.setups() == null) {
                continue;
            }
            template.setups().forEach(setup -> {
                if (setup instanceof ObjectNode object) {
                    var copy = object.deepCopy();
                    copy.put("id", template.id() + ":" + object.path("id").asString("setup"));
                    texts.add(copy.toString());
                }
            });
        }
        return texts;
    }

    public Optional<String> starter(String id) {
        return starterTexts().stream().filter(text -> {
            try {
                return id.equals(mapper.readTree(text).path("id").asString(""));
            } catch (JacksonException e) {
                return false;
            }
        }).findFirst();
    }

    private List<String> starterFiles() {
        return starterText("index.json").map(text -> {
            try {
                return mapper.readValue(text, new TypeReference<List<String>>() {
                });
            } catch (JacksonException e) {
                log.warn("Unable to read the starter setup index", e);
                return List.<String>of();
            }
        }).orElse(List.of());
    }

    private Optional<String> starterText(String file) {
        try (InputStream in = SetupService.class.getClassLoader().getResourceAsStream(STARTERS + file)) {
            return in == null ? Optional.empty() : Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.warn("Unable to read {}", file, e);
            return Optional.empty();
        }
    }

    private static String uniqueName(DeviceSave deviceSave, String base) {
        var name = base;
        for (var i = 2; deviceSave.getProfile(name).isPresent(); i++) {
            name = base + " " + i;
        }
        return name;
    }

    private DeviceSave deviceSave(String serial) {
        var deviceSave = saveService.get().getDevices().get(serial);
        if (deviceSave == null) {
            throw new NotFoundException("Device not found: " + serial);
        }
        return deviceSave;
    }

    private static DeviceDescriptor descriptor(DeviceSave deviceSave) {
        var descriptor = deviceSave.getCapabilities();
        if (descriptor == null) {
            throw new SetupException("Connect this device once before adding a setup to it");
        }
        return descriptor;
    }
}
