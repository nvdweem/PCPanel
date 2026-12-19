package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.setup.dto.SetupExport;

class SetupExporterTest {
    private static final ObjectMapper MAPPER = AppLikeMapper.build();
    private static final String ENDPOINT = "{0.0.0.00000000}.{11111111-2222-3333-4444-555555555555}";
    private static final SetupExporter EXPORTER = new SetupExporter(MAPPER, new ControlReferences(ControlReferencesTest.commandTypes()));

    private Profile profile;

    @BeforeEach
    void setUp() {
        profile = new Profile("Mine", () -> LightingConfig.createAllColor("#000000"));
    }

    private static Commands commands(String json) throws Exception {
        return MAPPER.readValue("{\"commands\":[" + json + "]}", Commands.class);
    }

    private SetupExport export(boolean keepDiscord) {
        return EXPORTER.export(DescriptorFactory.forType(DeviceType.PCPANEL_PRO), profile,
                new SetupExporter.Options("Mixer", "me", "A mixer", keepDiscord), Map.of(ENDPOINT, "Speakers")::get);
    }

    private JsonNode tree(SetupExport export) throws Exception {
        return MAPPER.readTree(export.json());
    }

    @Test
    void aLinuxSinkIsNamedLikeAWindowsEndpoint() throws Exception {
        var sink = "alsa_output.pci-0000_00_1f.3.analog-stereo";
        profile.getDialData().put(0, commands("{\"_type\":\"volume.device\",\"deviceId\":\"" + sink + "\"}"));

        var export = EXPORTER.export(DescriptorFactory.forType(DeviceType.PCPANEL_PRO), profile,
                new SetupExporter.Options("Mixer", null, null, false), Map.of(sink, "Built-in Audio")::get);

        assertEquals("Built-in Audio", tree(export).at("/controls/knob0/dial/commands/0/deviceId").asText());
    }

    @Test
    void controlsAreNamedByIdWithTheirActions() throws Exception {
        profile.getButtonData().put(0, commands("{\"_type\":\"keyboard.media\",\"button\":\"playPause\"}"));

        var json = tree(export(false));

        assertEquals(1, json.get("formatVersion").asInt());
        assertEquals("pcpanel:PCPANEL_PRO", json.get("target").asText());
        assertEquals("Mixer", json.get("name").asText());
        assertEquals("keyboard.media", json.at("/controls/knob0/press/commands/0/_type").asText());
    }

    @Test
    void credentialsInRequestsAreRemoved() throws Exception {
        profile.getButtonData().put(1, commands("""
                {"_type":"output.http-request","url":"https://example.org/api?token=s3cr3t&room=1","method":"POST",
                 "headers":"Authorization: Bearer s3cr3t\\nAccept: text/plain","body":"","apiKey":"s3cr3t"}"""));

        var export = export(false);

        assertFalse(export.json().contains("s3cr3t"), export.json());
        assertTrue(export.json().contains("room=1"));
        assertTrue(export.json().contains("Accept: text/plain"));
        assertTrue(export.review().stream().anyMatch(r -> r.contains("example.org")), export.review().toString());
    }

    @Test
    void credentialsInAddressesAndBodiesAreRemoved() throws Exception {
        profile.getButtonData().put(1, commands("""
                {"_type":"output.http-request","url":"https://user:hunter2@example.org/hook","method":"POST","headers":"",
                 "body":"{\\"api_key\\":\\"hunter2\\",\\"room\\":1}"}"""));

        var export = export(false);

        assertFalse(export.json().contains("hunter2"), export.json());
        assertTrue(export.review().stream().anyMatch(r -> r.contains("https://example.org/hook")), export.review().toString());
    }

    @Test
    void anUnknownAudioDeviceKeepsItsIdAndIsListed() throws Exception {
        var other = "{0.0.0.00000000}.{99999999-2222-3333-4444-555555555555}";
        profile.getDialData().put(0, commands("{\"_type\":\"volume.device\",\"deviceId\":\"" + other + "\",\"unMuteOnVolumeChange\":false}"));
        profile.getButtonData().put(1, commands("{\"_type\":\"keyboard.media\",\"button\":\"next\",\"apps\":[\"" + ENDPOINT + "\"]}"));

        var export = export(false);

        assertEquals(other, tree(export).at("/controls/knob0/dial/commands/0/deviceId").asText());
        assertTrue(export.review().stream().anyMatch(r -> r.contains("audio device")), export.review().toString());
        assertEquals("Speakers", tree(export).at("/controls/knob1/press/commands/0/apps/0").asText(), "ids inside lists too");
    }

    @Test
    void aReferenceToAControlWithoutIdIsLeftOut() throws Exception {
        profile.getButtonData().put(0, commands("{\"_type\":\"profile.select-bank\",\"control\":40,\"bank\":\"next\"}"));

        var export = export(false);

        assertEquals(0, tree(export).at("/controls/knob0/press/commands").size());
    }

    @Test
    void audioDevicesAreNamedNotNumbered() throws Exception {
        profile.getDialData().put(0, commands("{\"_type\":\"volume.device\",\"deviceId\":\"" + ENDPOINT + "\",\"unMuteOnVolumeChange\":false}"));

        var export = export(false);

        assertFalse(export.json().contains("11111111-2222"));
        assertEquals("Speakers", tree(export).at("/controls/knob0/dial/commands/0/deviceId").asText());
    }

    @Test
    void discordMembersAreLeftOutUnlessKept() throws Exception {
        profile.getDialData().put(0, commands("""
                {"_type":"com.getpcpanel.discord.command.CommandDiscordUserVolume","username":"bob"},
                {"_type":"discord.volume","target":"mic","clearMuteOnChange":false}"""));

        var dropped = export(false);
        var kept = export(true);

        assertFalse(dropped.json().contains("bob"));
        assertEquals(1, tree(dropped).at("/controls/knob0/dial/commands").size(), "your own mic stays");
        assertTrue(dropped.review().stream().anyMatch(r -> r.contains("Discord")), dropped.review().toString());
        assertTrue(kept.json().contains("bob"));
        assertEquals(java.util.List.of("bob"), kept.discordNames());
    }

    @Test
    void homeAssistantServersAreLeftToTheImporter() throws Exception {
        profile.getButtonData().put(0, commands("{\"_type\":\"homeassistant.action\",\"server\":\"abc-123\",\"action\":\"light.toggle\"}"));

        var json = tree(export(false));

        assertTrue(json.at("/controls/knob0/press/commands/0/server").isMissingNode());
    }

    @Test
    void controlReferencesAreIds() throws Exception {
        profile.getButtonData().put(0, commands("{\"_type\":\"profile.select-bank\",\"control\":5,\"bank\":\"next\"}"));

        assertEquals("slider0", tree(export(false)).at("/controls/knob0/press/commands/0/control").asText());
    }
}
