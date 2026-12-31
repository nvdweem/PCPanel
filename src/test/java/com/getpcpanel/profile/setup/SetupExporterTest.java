package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.setup.dto.SetupExport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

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

        assertEquals("Built-in Audio", tree(export).at("/controls/knob0/dial/commands/0/deviceId").asString(""));
    }

    @Test
    void controlsAreNamedByIdWithTheirActions() throws Exception {
        profile.getButtonData().put(0, commands("{\"_type\":\"keyboard.media\",\"button\":\"playPause\"}"));

        var json = tree(export(false));

        assertEquals(1, json.get("formatVersion").asInt(0));
        assertEquals("pcpanel:PCPANEL_PRO", json.get("target").asString(""));
        assertEquals("Mixer", json.get("name").asString(""));
        assertEquals("keyboard.media", json.at("/controls/knob0/press/commands/0/_type").asString(""));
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

        assertEquals(other, tree(export).at("/controls/knob0/dial/commands/0/deviceId").asString(""));
        assertTrue(export.review().stream().anyMatch(r -> r.contains("audio device")), export.review().toString());
        assertEquals("Speakers", tree(export).at("/controls/knob1/press/commands/0/apps/0").asString(""), "ids inside lists too");
    }

    @Test
    void aReferenceToAControlWithoutIdIsLeftOut() throws Exception {
        profile.getButtonData().put(0, commands("{\"_type\":\"volume.choose-app\",\"control\":40}"));

        var export = export(false);

        assertEquals(0, tree(export).at("/controls/knob0/press/commands").size());
    }

    @Test
    void audioDevicesAreNamedNotNumbered() throws Exception {
        profile.getDialData().put(0, commands("{\"_type\":\"volume.device\",\"deviceId\":\"" + ENDPOINT + "\",\"unMuteOnVolumeChange\":false}"));

        var export = export(false);

        assertFalse(export.json().contains("11111111-2222"));
        assertEquals("Speakers", tree(export).at("/controls/knob0/dial/commands/0/deviceId").asString(""));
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
        profile.getButtonData().put(0, commands("{\"_type\":\"volume.choose-app\",\"control\":5}"));

        assertEquals("slider0", tree(export(false)).at("/controls/knob0/press/commands/0/control").asString(""));
    }

    @Test
    void anAgentsCopyLacksWhatItNeverSees() throws Exception {
        profile.getButtonData().put(0, commands("""
                {"_type":"keyboard.keystroke","type":"TEXT","text":"hunter2"},
                {"_type":"clipboard.set","text":"hunter3"},
                {"_type":"program.run","command":"mysql --password=hunter4 db"},
                {"_type":"analogbands.change","commands":{"commands":[{"_type":"program.run","command":"curl -u me:hunter5 https://example.org"}]}}"""));
        var bank = new Bank();
        bank.setName("Two");
        bank.setButtonData(commands("{\"_type\":\"keyboard.keystroke\",\"type\":\"TEXT\",\"text\":\"hunter6\"}"));
        var banks = new ControlBanks();
        banks.setFirstName("One");
        banks.setBanks(List.of(bank));
        profile.getBanks().put(1, banks);
        var descriptor = DescriptorFactory.forType(DeviceType.PCPANEL_PRO);

        var agents = EXPORTER.export(descriptor, profile, new SetupExporter.Options("Mixer", null, null, true, List.of(), Map.of(), true), id -> null);

        assertFalse(agents.json().contains("hunter"), agents.json());
        assertFalse(agents.review().toString().contains("hunter"), agents.review().toString());
        assertEquals("text", tree(agents).at("/controls/knob0/press/commands/0/hidden/0").asString(""));
        assertEquals("command", tree(agents).at("/controls/knob0/press/commands/2/hidden/0").asString(""));
        var own = export(true);
        assertTrue(own.json().contains("hunter2") && own.json().contains("hunter6"), "the user's own export keeps them");

        var imported = new SetupImporter(MAPPER, new ControlReferences(ControlReferencesTest.commandTypes()), name -> null)
                .apply(descriptor, agents.json(), "Copy", true, () -> LightingConfig.createAllColor("#000000"));
        var back = MAPPER.writeValueAsString(imported.getButtonData().get(0));
        assertTrue(back.contains("\"text\":\"\""), back);
        assertFalse(back.contains("hidden"), back);
    }

    @Test
    void keysInThePathOfAnAddressAreRemoved() {
        assertEquals("https://discord.com/api/webhooks//", SetupExporter.cleanUrl("https://discord.com/api/webhooks/1234567890/AbC-dEf_123456789012345678"));
        assertEquals("https://api.telegram.org//sendMessage?chat_id=5", SetupExporter.cleanUrl("https://api.telegram.org/bot123456:AAH-abc_DEF/sendMessage?chat_id=5"));
        assertEquals("https://maker.ifttt.com/trigger/lamp/with/key/", SetupExporter.cleanUrl("https://maker.ifttt.com/trigger/lamp/with/key/dQw4w9WgXcQ"));
        assertEquals("http://ha.local:8123/api/webhook/", SetupExporter.cleanUrl("http://ha.local:8123/api/webhook/desk-lamp"));
        assertEquals("https://hooks.slack.com/services/T0001/B0001/", SetupExporter.cleanUrl("https://hooks.slack.com/services/T0001/B0001/aB3dE6gH9jK2mN5pQ8sT1vW4"));
        assertEquals("https://example.com/x/?a=1", SetupExporter.cleanUrl("https://example.com/x/0123456789abcdef0123456789abcdef?a=1"));
    }

    @Test
    void anOrdinaryPathStaysAsItIs() {
        for (var url : List.of("http://192.168.1.20/api/lights/living-room-ceiling-lamp-2/state", "https://example.com/api/webhook/{{ name }}",
                "https://example.com/a/{{ value }}/b?x=1#top", "https://example.com", "http://nas.local:8080/")) {
            assertEquals(url, SetupExporter.cleanUrl(url));
        }
    }

    @Test
    void theCodeOfAnAlarmAndAPasswordOnACommandLineAreHidden() {
        var alarm = (ObjectNode) MAPPER.readTree("{\"_type\":\"homeassistant.action\",\"action\":\"action: alarm_control_panel.alarm_disarm\\ndata:\\n  code: 1234\\n\"}");
        var run = (ObjectNode) MAPPER.readTree("{\"_type\":\"program.run\",\"command\":\"sshpass -p hunter2 ssh nas reboot\"}");

        assertEquals(List.of("action"), CommandSecrets.hide(alarm));
        assertEquals(List.of("command"), CommandSecrets.hide(run));

        assertFalse(alarm.toString().contains("1234"));
        assertTrue(alarm.path("action").asString("").contains("alarm_disarm"));
        assertEquals("sshpass -p  ssh nas reboot", run.path("command").asString(""));
    }
}
