package com.getpcpanel.profile.setup;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.commands.CommandModule;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.rest.DeviceResource;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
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

/** Exports a device's profile as a setup, imports one as a new profile, and lists the setups that ship with the app. */
@Log4j2
@ApplicationScoped
public class SetupService {
    static final String STARTERS = "setups/";

    @Inject ObjectMapper mapper;
    @Inject @All List<CommandModule> modules;
    @Inject SaveService saveService;
    @Inject ISndCtrl sndCtrl;

    private volatile ControlReferences references;

    private ControlReferences references() {
        if (references == null) {
            references = new ControlReferences(modules.stream().flatMap(m -> m.commandTypes().stream()).toList());
        }
        return references;
    }

    public SetupExport export(String serial, SetupExportRequest request) {
        var deviceSave = deviceSave(serial);
        var profile = deviceSave.getProfile(request.profile()).orElseThrow(() -> new NotFoundException("Profile not found: " + request.profile()));
        var names = new HashMap<String, String>();
        sndCtrl.devices().forEach(d -> names.put(d.id(), d.name()));
        var options = new SetupExporter.Options(StringUtils.defaultIfBlank(request.name(), profile.getName()), request.author(), request.description(), request.keepDiscord());
        return new SetupExporter(mapper, references()).export(descriptor(deviceSave), profile, options, names::get);
    }

    public SetupPreview preview(String serial, String text) {
        return new SetupImporter(mapper, references()).preview(descriptor(deviceSave(serial)), text);
    }

    /** Adds the setup to the device as a new profile (never replacing one) in one save. */
    public Profile apply(String serial, String text, boolean confirmed) {
        var deviceSave = deviceSave(serial);
        var importer = new SetupImporter(mapper, references());
        var descriptor = descriptor(deviceSave);
        var name = uniqueName(deviceSave, importer.preview(descriptor, text).name());
        var profile = importer.apply(descriptor, text, name, confirmed, DeviceResource.defaultLightingFor(deviceSave));
        deviceSave.getProfiles().add(profile);
        saveService.save();
        log.info("Added profile {} to {} from a setup", name, serial);
        return profile;
    }

    /** The setups that ship with the app for this device, or for every device when {@code serial} is blank. */
    public List<StarterSetupDto> starters(String serial) {
        var target = StringUtils.isBlank(serial) ? null : SetupTarget.of(descriptor(deviceSave(serial)));
        var result = new ArrayList<StarterSetupDto>();
        for (var file : starterFiles()) {
            starterText(file).ifPresent(text -> {
                try {
                    var tree = mapper.readTree(text);
                    var starter = new StarterSetupDto(tree.path("id").asText(file), tree.path("name").asText(file), tree.path("description").asText(null),
                            tree.path("target").asText(""));
                    if (target == null || target.equals(starter.target())) {
                        result.add(starter);
                    }
                } catch (IOException e) {
                    log.warn("Unable to read starter setup {}", file, e);
                }
            });
        }
        return result;
    }

    public Optional<String> starter(String id) {
        return starterFiles().stream().map(this::starterText).flatMap(Optional::stream).filter(text -> {
            try {
                return id.equals(mapper.readTree(text).path("id").asText());
            } catch (IOException e) {
                return false;
            }
        }).findFirst();
    }

    private List<String> starterFiles() {
        return starterText("index.json").map(text -> {
            try {
                return mapper.readValue(text, new TypeReference<List<String>>() {
                });
            } catch (IOException e) {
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
