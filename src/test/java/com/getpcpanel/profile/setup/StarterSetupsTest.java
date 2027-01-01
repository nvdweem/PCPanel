package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.provider.deej.DeejSerialProvider;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import org.junit.jupiter.api.Test;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.integration.volume.EverythingElse;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.profile.dto.LightingConfig;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Every setup that ships applies on its kind of device, with every control and action it names. */
class StarterSetupsTest {
    private static final ObjectMapper MAPPER = AppLikeMapper.build();
    private static final SetupImporter IMPORTER = new SetupImporter(MAPPER, new ControlReferences(ControlReferencesTest.commandTypes()));

    static Stream<String> starters() throws IOException {
        return MAPPER.readValue(resource("index.json"), new TypeReference<List<String>>() {
        }).stream();
    }

    private static String resource(String name) throws IOException {
        try (var in = StarterSetupsTest.class.getClassLoader().getResourceAsStream(SetupService.STARTERS + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static DeviceDescriptor deviceFor(String target) throws IOException {
        var kind = target.substring(target.indexOf(':') + 1);
        if (target.startsWith("pcpanel:")) {
            return DescriptorFactory.forType(DeviceType.valueOf(kind));
        }
        if (target.startsWith("deej:")) {
            return DeejSerialProvider.buildDescriptor("deej", Integer.parseInt(kind));
        }
        try (var in = StarterSetupsTest.class.getClassLoader().getResourceAsStream("midi-templates/" + kind + ".json")) {
            assertNotNull(in, "no shipped template " + kind);
            var template = MidiTemplate.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            return TemplateDescriptorFactory.build(MidiProvider.PROVIDER_ID, template.name(), template, new HashMap<>());
        }
    }

    @ParameterizedTest
    @MethodSource("starters")
    void appliesOnItsDevice(String file) throws IOException {
        var text = resource(file);
        var tree = MAPPER.readTree(text);
        var device = deviceFor(tree.path("target").asString(""));

        var preview = IMPORTER.preview(device, text);
        var profile = IMPORTER.apply(device, text, "Starter", true, () -> LightingConfig.createAllColor("#000000"));

        assertEquals(List.of(), preview.skipped(), "every control and control reference exists");
        assertEquals(tree.path("controls").size(), preview.controls());
        assertFalse(profile.getDialData().isEmpty() && profile.getButtonData().isEmpty());
    }

    /** A device starts with one without a question, so none may run anything on the PC. */
    @ParameterizedTest
    @MethodSource("starters")
    void fillsTheProfileADeviceStartsWith(String file) throws IOException {
        var text = resource(file);
        var device = deviceFor(MAPPER.readTree(text).path("target").asString(""));
        var profile = new Profile("profile1", () -> LightingConfig.createAllColor("#000000"));

        IMPORTER.applyTo(profile, device, text, false, CurveDefinition::id);

        assertEquals("profile1", profile.getName());
        var added = IMPORTER.apply(device, text, "Other", false, () -> LightingConfig.createAllColor("#000000"));
        assertFalse(profile.getDialData().isEmpty());
        assertEquals(added.getDialData().toString(), profile.getDialData().toString());
        assertEquals(added.getButtonData().toString(), profile.getButtonData().toString());
    }

    /** A volume straight through is loud almost at once. */
    @Test
    void theVolumesOfTheDeskMixerRunLogarithmic() throws IOException {
        var text = resource("desk-mixer-everyday.json");
        var profile = IMPORTER.apply(deviceFor("midi-template:desk-mixer"), text, "Mixer", false, () -> LightingConfig.createAllColor("#000000"));

        profile.getDialData().forEach((index, commands) -> {
            var volume = commands.getCommands().stream().anyMatch(c -> c.getClass().getSimpleName().contains("Volume"));
            assertEquals(volume, profile.getKnobSettings(index).isLogarithmic(), commands.toString());
        });
        assertEquals(7, profile.getNotifications().size(), "four mutes, sound, microphone and play");
        assertTrue(profile.getNotifications().values().stream().allMatch(l -> TemplatePicture.hasIcon(l.getFirst().icon())));
    }

    @ParameterizedTest
    @MethodSource("starters")
    void otherAppsAreNamedAsTheAppNamesThem(String file) throws IOException {
        var text = resource(file);
        if (text.contains("without their own")) {
            assertTrue(text.contains("\"" + EverythingElse.TOKEN + "\""), file);
        }
    }
}
