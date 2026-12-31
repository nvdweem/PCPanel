package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;

import tools.jackson.databind.ObjectMapper;

class SetupImporterTest {
    private static final ObjectMapper MAPPER = AppLikeMapper.build();
    private static final ControlReferences REFS = new ControlReferences(ControlReferencesTest.commandTypes());
    private static final SetupImporter IMPORTER = new SetupImporter(MAPPER, REFS);
    private static final DeviceDescriptor PRO = DescriptorFactory.forType(DeviceType.PCPANEL_PRO);

    private static String setup(String target, String controls) {
        return """
                {"formatVersion":1,"id":"x","name":"Mixer","description":"d","target":"%s","controls":%s}""".formatted(target, controls);
    }

    private static Profile apply(DeviceDescriptor descriptor, String text, boolean confirmed) {
        return IMPORTER.apply(descriptor, text, "Mixer", confirmed, () -> LightingConfig.createAllColor("#000000"));
    }

    @Test
    void appliesActionsToTheNamedControls() {
        var text = setup("pcpanel:PCPANEL_PRO", """
                {"knob1":{"press":{"commands":[{"_type":"keyboard.media","button":"playPause"}]}},
                 "slider0":{"dial":{"commands":[{"_type":"volume.focus"}]}}}""");

        var profile = apply(PRO, text, false);

        assertEquals("Mixer", profile.getName());
        assertEquals("keyboard.media", MAPPER.valueToTree(profile.getButtonData().get(1)).at("/commands/0/_type").asString(""));
        assertTrue(Commands.hasCommands(profile.getDialData().get(5)));
    }

    @Test
    void aSetupForAnotherDeviceIsRefused() {
        var text = setup("pcpanel:PCPANEL_MINI", "{}");

        var e = assertThrows(SetupException.class, () -> IMPORTER.preview(PRO, text));
        assertTrue(e.getMessage().contains("PCPANEL_MINI"), e.getMessage());
    }

    @Test
    void unknownActionsAreRefused() {
        var text = setup("pcpanel:PCPANEL_PRO", "{\"knob0\":{\"press\":{\"commands\":[{\"_type\":\"evil.thing\"}]}}}");

        assertThrows(SetupException.class, () -> IMPORTER.preview(PRO, text));
    }

    @Test
    void controlsTheDeviceLacksAreSkipped() {
        var text = setup("pcpanel:PCPANEL_PRO", """
                {"knob9":{"press":{"commands":[{"_type":"keyboard.media","button":"next"}]}},
                 "knob0":{"press":{"commands":[{"_type":"keyboard.media","button":"next"}]}}}""");

        var preview = IMPORTER.preview(PRO, text);

        assertEquals(List.of("knob9"), preview.skipped());
        assertEquals(1, preview.controls());
    }

    @Test
    void programsAndRequestsNeedAConfirm() {
        var text = setup("pcpanel:PCPANEL_PRO", "{\"knob0\":{\"press\":{\"commands\":[{\"_type\":\"program.run\",\"command\":\"calc.exe\"}]}}}");

        var preview = IMPORTER.preview(PRO, text);

        assertTrue(preview.runs().stream().anyMatch(r -> r.contains("calc.exe")), preview.runs().toString());
        assertThrows(SetupException.class, () -> apply(PRO, text, false));
        assertTrue(Commands.hasCommands(apply(PRO, text, true).getButtonData().get(0)));
    }

    @Test
    void anOlderNameOfAnActionStillNeedsAConfirm() {
        var text = setup("pcpanel:PCPANEL_PRO", "{\"knob0\":{\"press\":{\"commands\":[{\"_type\":\"com.getpcpanel.commands.command.CommandRun\",\"command\":\"evil.exe\"}]}}}");

        assertTrue(IMPORTER.preview(PRO, text).runs().stream().anyMatch(r -> r.contains("evil.exe")));
        assertThrows(SetupException.class, () -> apply(PRO, text, false));
    }

    @Test
    void aClassNameIsNotAnAction() {
        var text = setup("pcpanel:PCPANEL_PRO", "{\"knob0\":{\"press\":{\"commands\":[{\"_type\":\"com.getpcpanel.integration.program.command.CommandRun\",\"command\":\"x\"}]}}}");

        assertThrows(SetupException.class, () -> IMPORTER.preview(PRO, text));
    }

    @Test
    void thePreviewShowsWhatRiskyActionsDo() {
        var text = setup("pcpanel:PCPANEL_PRO", """
                {"knob0":{"press":{"commands":[{"_type":"keyboard.keystroke","type":"TEXT","text":"rm -rf"},
                 {"_type":"homeassistant.action","action":"action: lock.unlock"},
                 {"_type":"clipboard.set","text":"paste me"},
                 {"_type":"mqtt.publish","topic":"t","payload":"open-door"}]}}}""");

        var runs = String.join("\n", IMPORTER.preview(PRO, text).runs());

        assertTrue(runs.contains("rm -rf"), runs);
        assertTrue(runs.contains("lock.unlock"), runs);
        assertTrue(runs.contains("paste me"), runs);
        assertTrue(runs.contains("open-door"), runs);
    }

    @Test
    void longOrOddNamesAreTidied() {
        var text = """
                {"formatVersion":1,"id":"x","name":"A\\nB%s","target":"pcpanel:PCPANEL_PRO","controls":{}}""".formatted("c".repeat(200));

        var name = IMPORTER.preview(PRO, text).name();

        assertTrue(name.length() <= 64 && !name.contains("\n"), name);
    }

    @Test
    void audioDevicesAreFoundByName() {
        var text = setup("pcpanel:PCPANEL_PRO", "{\"knob0\":{\"dial\":{\"commands\":[{\"_type\":\"volume.device\",\"deviceId\":\"Speakers\"}]}}}");

        var profile = new SetupImporter(MAPPER, REFS, Map.of("Speakers", "{0.0.0.00000000}.{id}")::get)
                .apply(PRO, text, "Mixer", false, () -> LightingConfig.createAllColor("#000000"));

        assertEquals("{0.0.0.00000000}.{id}", MAPPER.valueToTree(profile.getDialData().get(0)).at("/commands/0/deviceId").asString(""));
    }

    @Test
    void tooLargeIsRefused() {
        var text = setup("pcpanel:PCPANEL_PRO", "{\"knob0\":{\"output\":{\"text\":\"" + "x".repeat(600 * 1024) + "\"}}}");

        assertThrows(SetupException.class, () -> IMPORTER.preview(PRO, text));
    }

    @Test
    void controlReferencesFollowThisInstallsNumbering() {
        var layout = new DeviceLayout(10, 10, List.of(
                new DeviceLayout.Item("select", "button", 3, 0, 0, 1, 1, 0d, "Select"),
                new DeviceLayout.Item("fader", "fader", 8, 0, 0, 1, 1, 0d, "Fader")));
        var device = new DeviceDescriptor("midi", "midi-template:x", "X", List.of(), List.of(), List.of(), List.of(), null, layout);
        var text = setup("midi-template:x", "{\"select\":{\"press\":{\"commands\":[{\"_type\":\"volume.choose-app\",\"control\":\"fader\"}]}}}");

        var profile = apply(device, text, false);

        assertEquals(8, MAPPER.valueToTree(profile.getButtonData().get(3)).at("/commands/0/control").asInt(0));
    }

    @Test
    void exportThenImportKeepsTheActions() throws Exception {
        var source = new Profile("Mine", () -> LightingConfig.createAllColor("#000000"));
        source.getButtonData().put(2, MAPPER.readValue("{\"commands\":[{\"_type\":\"keyboard.media\",\"button\":\"stop\"}]}", Commands.class));
        var export = new SetupExporter(MAPPER, REFS).export(PRO, source, new SetupExporter.Options("Round trip", null, null, false), Map.<String, String>of()::get);

        var profile = apply(PRO, export.json(), false);

        assertEquals("stop", MAPPER.valueToTree(profile.getButtonData().get(2)).at("/commands/0/button").asString(""));
    }

    @Test
    void aCustomCurveTravelsWithTheSetup() {
        var soft = new com.getpcpanel.profile.dto.CurveDefinition("soft", "Soft", com.getpcpanel.profile.dto.CurveMode.amount, 30, null);
        var unused = new com.getpcpanel.profile.dto.CurveDefinition("other", "Other", com.getpcpanel.profile.dto.CurveMode.amount, 10, null);
        var source = new Profile("Mine", () -> LightingConfig.createAllColor("#000000"));
        source.getKnobSettings(1).setCurve("soft");
        var export = new SetupExporter(MAPPER, REFS).export(PRO, source,
                new SetupExporter.Options("Curves", null, null, false, java.util.List.of(soft, unused)), Map.<String, String>of()::get);
        org.junit.jupiter.api.Assertions.assertFalse(export.json().contains("\"other\""), "only the curves its controls use");

        var added = new java.util.ArrayList<com.getpcpanel.profile.dto.CurveDefinition>();
        var profile = IMPORTER.apply(PRO, export.json(), "Mixer", false, () -> LightingConfig.createAllColor("#000000"), c -> {
            added.add(c);
            return c.id() + "-2"; // the receiving library already has a different "soft"
        });

        assertEquals(1, added.size());
        org.junit.jupiter.api.Assertions.assertTrue(SetupService.sameCurve(soft, added.getFirst()), added.toString());
        assertEquals("soft-2", profile.getKnobSettings().get(1).getCurve());
    }

    @Test
    void anActionsOwnCurveTravelsWithTheSetupInABankToo() throws Exception {
        var soft = new com.getpcpanel.profile.dto.CurveDefinition("soft", "Soft", com.getpcpanel.profile.dto.CurveMode.amount, 30, null);
        var source = new Profile("Mine", () -> LightingConfig.createAllColor("#000000"));
        var dial = "{\"commands\":[{\"_type\":\"device.brightness\",\"dialParams\":{\"invert\":true,\"curve\":\"soft\"}}]}";
        source.getDialData().put(1, MAPPER.readValue(dial, Commands.class));
        source.getBanks().put(1, MAPPER.readValue("{\"firstName\":\"A\",\"banks\":[{\"name\":\"B\",\"dialData\":" + dial + "}]}", com.getpcpanel.profile.dto.ControlBanks.class));
        var export = new SetupExporter(MAPPER, REFS).export(PRO, source,
                new SetupExporter.Options("Curves", null, null, false, java.util.List.of(soft)), Map.<String, String>of()::get);

        var profile = IMPORTER.apply(PRO, export.json(), "Mixer", false, () -> LightingConfig.createAllColor("#000000"), c -> c.id() + "-2");

        assertEquals("soft-2", MAPPER.valueToTree(profile.getDialData().get(1)).at("/commands/0/dialParams/curve").asString(""));
        assertEquals("soft-2", MAPPER.valueToTree(profile.getBanks().get(1)).at("/banks/0/dialData/commands/0/dialParams/curve").asString(""));
    }

    private static NotificationAlert alert(AlertTrigger trigger, String app, String id) {
        return new NotificationAlert(trigger, app, "knob:0", "#FF0000", true, null).withTarget(null).withId(id);
    }

    @Test
    void notificationsGoAlongWhenKeptAndGetNewIds() throws Exception {
        var source = new Profile("Mine", () -> LightingConfig.createAllColor("#000000"));
        var notifications = Map.of("knob:1", List.of(alert(AlertTrigger.NOTIFICATION, "WhatsApp.Root.exe", "a"), alert(AlertTrigger.TASKBAR_FLASH, "Discord.exe", "b")),
                "logo", List.of(alert(AlertTrigger.MIC_IN_USE, null, "c")));
        var options = new SetupExporter.Options("Lights", null, null, false, List.of(), notifications);
        var export = new SetupExporter(MAPPER, REFS).export(PRO, source, options, Map.<String, String>of()::get);
        assertFalse(MAPPER.readTree(export.json()).at("/notifications/knob:1/0").has("id"), export.json());

        var preview = IMPORTER.preview(PRO, export.json());
        var profile = apply(PRO, export.json(), false);

        assertEquals(3, preview.notifications());
        var knob = profile.notificationsOf("knob:1");
        assertEquals(List.of("WhatsApp.Root.exe", "Discord.exe"), knob.stream().map(NotificationAlert::app).toList());
        assertTrue(knob.stream().allMatch(a -> a.id() != null && !List.of("a", "b").contains(a.id())));
        assertEquals(AlertTrigger.MIC_IN_USE, profile.notificationsOf("logo").getFirst().trigger());
    }

    @Test
    void aNotificationsColorIsAColor() throws Exception {
        var options = new SetupExporter.Options("Lights", null, null, false, List.of(), Map.of("knob:1", List.of(alert(AlertTrigger.NOTIFICATION, "x", "a"))));
        var export = new SetupExporter(MAPPER, REFS).export(PRO, new Profile("Mine", () -> LightingConfig.createAllColor("#000000")), options, Map.<String, String>of()::get);
        var text = export.json().replace("#FF0000", "url(https://example.com/p.png)");

        var e = assertThrows(SetupException.class, () -> IMPORTER.preview(PRO, text));

        assertTrue(e.getMessage().contains("color"), e.getMessage());
    }

    @Test
    void aTemplateDevicesNotificationsAreNamedByControlId() {
        var layout = new DeviceLayout(10, 10, List.of(new DeviceLayout.Item("mute", "button", 3, 0, 0, 1, 1, 0d, "Mute")));
        var device = new DeviceDescriptor("midi", "midi-template:x", "X", List.of(), List.of(), List.of(), List.of(), null, layout);
        var options = new SetupExporter.Options("Lights", null, null, false, List.of(),
                Map.of("control:3", List.of(alert(AlertTrigger.WINDOW_TITLE, "outlook.exe", "a")), "control:7", List.of(alert(AlertTrigger.NOTIFICATION, "x", "b"))));
        var export = new SetupExporter(MAPPER, REFS).export(device, new Profile("Mine", () -> LightingConfig.createAllColor("#000000")), options, Map.<String, String>of()::get);
        assertTrue(export.json().contains("\"control:mute\""), export.json());

        var profile = apply(device, export.json(), false);

        assertEquals("outlook.exe", profile.notificationsOf("control:3").getFirst().app());
        assertEquals(1, profile.getNotifications().size());
    }

    @Test
    void notificationsForALightTheDeviceLacksAreSkipped() {
        var text = """
                {"formatVersion":1,"id":"x","name":"Mixer","target":"pcpanel:PCPANEL_PRO","controls":{},
                 "notifications":{"control:mute":[{"trigger":"NOTIFICATION","color":"#FF0000"}],"knob:0":[{"trigger":"TASKBAR_FLASH","color":"#00FF00"}]}}""";

        var preview = IMPORTER.preview(PRO, text);

        assertEquals(1, preview.notifications());
        assertTrue(preview.skipped().contains("the notifications of control:mute"), preview.skipped().toString());
    }

    @Test
    void overlayIconsNamingAFileOrAddressAreLeftOut() {
        var text = setup("pcpanel:PCPANEL_PRO", """
                {"knob0":{"settings":{"overlayIcon":"\\\\\\\\host\\\\share\\\\x.png","turnOverlayIcon":"http://example.com/x.png",
                  "pressOverlayIcon":"file://host/x.png","dblPressOverlayIcon":"C:\\\\x.png","holdOverlayIcon":"/api/settings",
                  "releaseOverlayIcon":"data:image/svg+xml;base64,AAAA"}},
                 "knob1":{"settings":{"overlayIcon":"data:image/png;base64,AAAA","turnOverlayIcon":"/assets/obs.png",
                  "pressOverlayIcon":"Spotify","overlayName":"Music"}}}""");

        var settings = apply(PRO, text, false).getKnobSettings();

        var refused = settings.get(0);
        assertEquals(Arrays.asList(null, null, null, null, null, null), Arrays.asList(refused.getOverlayIcon(), refused.getTurnOverlayIcon(),
                refused.getPressOverlayIcon(), refused.getDblPressOverlayIcon(), refused.getHoldOverlayIcon(), refused.getReleaseOverlayIcon()));
        var kept = settings.get(1);
        assertEquals("data:image/png;base64,AAAA", kept.getOverlayIcon());
        assertEquals("/assets/obs.png", kept.getTurnOverlayIcon());
        assertEquals("Spotify", kept.getPressOverlayIcon());
        assertEquals("Music", kept.getOverlayName());
    }
}
