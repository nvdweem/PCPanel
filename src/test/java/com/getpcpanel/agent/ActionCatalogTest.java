package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.StubBeans;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationShow;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.dto.SensorLightConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig;
import com.getpcpanel.profile.dto.VisualizerConfig;
import com.getpcpanel.profile.setup.ControlReferences;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ResourceLock("cdi")
class ActionCatalogTest {
    @BeforeEach
    void beans() {
        StubBeans.install();
    }

    /** What a saved action holds besides what a user sets: an older name for the overlay, and values derived from others. */
    private static final Set<String> NOT_SET = Set.of("_type", "overlayText", "invert", "dialParams", "currentIdx");
    static final ObjectMapper MAPPER = AppLikeMapper.build();
    static final ActionCatalog CATALOG = catalog();

    @SuppressWarnings("unchecked")
    static List<Class<? extends Command>> types() {
        var types = new ArrayList<Class<? extends Command>>();
        for (var c : AppLikeMapper.scanProjectClasses()) {
            if (c.isAnnotationPresent(CommandMeta.class)) {
                types.add((Class<? extends Command>) c);
            }
        }
        return types;
    }

    private static ActionCatalog catalog() {
        return new ActionCatalog(MAPPER, types(), new ControlReferences(types()));
    }

    private static ObjectNode json(String text) throws Exception {
        return (ObjectNode) MAPPER.readTree(text.replace('\'', '"'));
    }

    /** A value of the field that differs from what an action has without it. */
    private static JsonNode sample(JsonNode field) throws Exception {
        return switch (field.path("is").asString("")) {
            case "text", "formula" -> MAPPER.readTree("\"x\"");
            case "texts" -> MAPPER.readTree("[\"x\"]");
            case "number" -> MAPPER.readTree(String.valueOf(field.path("min").asInt(1) + 1));
            case "yesNo" -> MAPPER.readTree(String.valueOf(!field.path("default").asBoolean(false)));
            case "option" -> MAPPER.valueToTree(List.copyOf(names(field.path("options"))).getLast());
            case "control" -> MAPPER.readTree("3");
            case "actions" -> MAPPER.readTree("{\"commands\":[{\"_type\":\"webui.open\"}],\"type\":\"sequential\"}");
            case "positions" -> MAPPER.readTree("[{\"start\":1.0,\"end\":2.0,\"color\":\"#ffffff\",\"commands\":{\"commands\":[],\"type\":\"allAtOnce\"}}]");
            default -> throw new IllegalStateException(field.toString());
        };
    }

    private static List<String> names(JsonNode node) {
        var names = new ArrayList<String>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    @Test
    void everyFieldOfEveryActionIsDescribed() {
        var missing = new TreeSet<String>();
        for (var type : CATALOG.actions().keySet()) {
            if (CATALOG.about(type).isBlank()) {
                missing.add(type + " itself");
            }
            var saved = MAPPER.valueToTree(read(type));
            for (var name : names(saved)) {
                if (!NOT_SET.contains(name) && !CATALOG.fieldsOf(type).containsKey(name)) {
                    missing.add(type + "." + name);
                }
            }
        }
        assertEquals(Set.of(), missing, "Describe these in " + ActionCatalog.FILE);
    }

    private static Command read(String type) {
        try {
            return MAPPER.readValue("{\"_type\":\"" + type + "\"}", Command.class);
        } catch (Exception e) {
            throw new IllegalStateException(type, e);
        }
    }

    @Test
    void everyDescribedFieldIsKeptByItsAction() throws Exception {
        var wrong = new TreeSet<String>();
        for (var type : CATALOG.actions().keySet()) {
            for (var field : CATALOG.fieldsOf(type).entrySet()) {
                var value = sample(field.getValue());
                var action = MAPPER.createObjectNode().put("_type", type);
                action.set(field.getKey(), value);
                var kept = MAPPER.valueToTree(MAPPER.treeToValue(action, Command.class)).path(field.getKey());
                if (kept.isNumber() ? kept.asDouble(0) != value.asDouble(0) : !names(kept).containsAll(names(value)) || !kept.isObject() && !kept.equals(value)) {
                    wrong.add(type + "." + field.getKey() + ": " + value + " became " + kept);
                }
            }
        }
        assertEquals(Set.of(), wrong);
    }

    @Test
    void theOptionsAreTheOnesTheActionHas() throws Exception {
        for (var type : types()) {
            var id = type.getAnnotation(com.fasterxml.jackson.annotation.JsonTypeName.class).value();
            for (var property : AppLikeMapper.serialized(MAPPER, type).findProperties()) {
                if (property.getRawPrimaryType().isEnum()) {
                    var options = new TreeSet<String>();
                    for (var constant : property.getRawPrimaryType().getEnumConstants()) {
                        options.add(MAPPER.valueToTree(constant).asString(""));
                    }
                    assertEquals(options, new TreeSet<>(names(CATALOG.fieldsOf(id).get(property.getName()).path("options"))), id + "." + property.getName());
                }
            }
        }
    }

    @Test
    void theSettingsAreDescribed() {
        var settings = new KnobSetting().setCurve("x");
        settings.setOverlaySeconds(1);
        settings.setTurnOverlaySeconds(1);
        settings.setPressOverlaySeconds(1);
        settings.setDblPressOverlaySeconds(1);
        settings.setHoldOverlaySeconds(1);
        settings.setReleaseOverlaySeconds(1);
        assertDescribed("settings", settings, Set.of("logarithmic"));
        var output = new OutputSetting("t", "c");
        output.setLevel(OutputSetting.LevelSource.value);
        output.setLevelValue("1");
        output.setAudioSource("a");
        output.setZeroWhenMuted(true);
        output.setIcon("mic");
        assertDescribed("output", output, Set.of());
        var line = new NotificationAlert(NotificationAlert.AlertTrigger.NOTIFICATION, "a", "", "#000000", false, 1, true, List.of("a"), NotificationAlert.AlertEffect.BLINK, 1000, "p", "s",
                "#000000", 1, "i", "t", "c", "1", "x", "mic");
        assertDescribed("condition", line, Set.of("id", "target", "blink"));
        assertDescribed("conditionsShow", new NotificationShow(true, 3, true), Set.of());
        assertDescribed("lighting", LightingConfig.createAllColor("#000000"),
                Set.of("volumeBrightnessTrackingEnabled", "knobConfigs", "sliderConfigs", "sliderLabelConfigs", "logoConfig"));
        assertDescribed("light.knob", new SingleKnobLightingConfig(), Set.of());
        assertDescribed("light.slider", new SingleSliderLightingConfig(), Set.of());
        assertDescribed("light.sliderLabel", new SingleSliderLabelLightingConfig(), Set.of("followSlider"));
        assertDescribed("light.logo", new SingleLogoLightingConfig(), Set.of());
        assertDescribed("sensor", new SensorLightConfig(), Set.of());
        assertDescribed("visualizer", VisualizerConfig.create(), Set.of());
    }

    private static void assertDescribed(String group, Object value, Set<String> except) {
        var saved = new TreeSet<>(names(MAPPER.valueToTree(value)));
        saved.removeAll(except);
        assertEquals(saved, new TreeSet<>(CATALOG.group(group).keySet()), group);
    }

    @Test
    void fillsInWhatIsLeftOut() throws Exception {
        for (var entry : CATALOG.actions().entrySet()) {
            for (var kind : entry.getValue().kinds()) {
                var action = MAPPER.createObjectNode().put("_type", entry.getKey());
                CATALOG.complete(action, kind);
                assertTrue(MAPPER.treeToValue(action, Command.class) != null, entry.getKey());
            }
        }
        var volume = json("{'_type':'volume.process','processName':['a.exe'],'dialParams':{'invert':true}}");
        CATALOG.complete(volume, CommandKind.dial);
        assertEquals("", volume.path("device").asString("?"));
        assertEquals(0, volume.path("dialParams").path("moveEnd").asInt(-1));
        assertFalse(volume.path("unMuteOnVolumeChange").asBoolean(true));
    }

    @Test
    void anOlderIdBecomesTheCurrentOne() throws Exception {
        var action = json("{'_type':'com.getpcpanel.commands.command.CommandRun','command':'x'}");
        CATALOG.complete(action, CommandKind.button);
        assertEquals("program.run", action.path("_type").asString(""));
    }

    @Test
    void saysWhatIsWrong() {
        assertWrong("{'_type':'nothing.here'}", CommandKind.button, "nothing.here");
        assertWrong("{'_type':'com.getpcpanel.commands.command.CommandUnknown'}", CommandKind.button, "no action");
        assertWrong("{'_type':'volume.process'}", CommandKind.button, "only runs when turning");
        assertWrong("{'_type':'program.run'}", CommandKind.dial, "only runs on a press");
        assertWrong("{'_type':'program.run','comand':'x'}", CommandKind.button, "it has command");
        assertWrong("{'_type':'program.run','command':1}", CommandKind.button, "is text");
        assertWrong("{'_type':'volume.device-mute','muteType':'on'}", CommandKind.button, "toggle, mute, unmute");
        assertWrong("{'_type':'dial.set-value','value':101}", CommandKind.button, "from 0 to 100");
        assertWrong("{'_type':'volume.focus','dialParams':{'moveStart':200}}", CommandKind.dial, "from 0 to 100");
        assertWrong("{'_type':'volume.choose-app','control':2}", CommandKind.button, "control's id");
        assertWrong("{'_type':'dial.set-value','commands':{'commands':[{'_type':'program.run'}]}}", CommandKind.button, "only runs on a press");
        assertWrong("{'_type':'analogbands.ranges','bands':[{'start':5,'end':5}]}", CommandKind.dial, "starts before it ends");
        var deep = "{'_type':'webui.open'}";
        for (var i = 0; i < 6; i++) {
            deep = "{'_type':'analogbands.change','commands':{'commands':[" + deep + "]}}";
        }
        assertWrong(deep, CommandKind.dial, "");
    }

    private static void assertWrong(String action, CommandKind kind, String message) {
        var e = assertThrows(AgentException.class, () -> CATALOG.complete(json(action), kind), action);
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    @Test
    void everyChoiceSourceExists() {
        var sources = new TreeSet<String>();
        collect(MAPPER.valueToTree(Map.of("a", CATALOG.actions().keySet().stream().map(CATALOG::fieldsOf).toList(),
                "b", List.of(CATALOG.group("settings"), CATALOG.group("lighting"), CATALOG.group("sensor"), CATALOG.group("condition"), CATALOG.group(AgentSettings.GROUP)))), sources);
        for (var source : sources) {
            AgentChoices.Source.valueOf(source);
        }
        assertFalse(sources.isEmpty());
    }

    private static void collect(JsonNode node, Set<String> sources) {
        if (node.path("choices").isString()) {
            sources.add(node.path("choices").asString(""));
        }
        node.forEach(child -> collect(child, sources));
    }

    @Test
    void everyActionWithAStateSaysWhenItsLightIsOn() {
        for (var type : CATALOG.actions().keySet()) {
            if (read(type) instanceof com.getpcpanel.commands.command.StateReadable) {
                assertTrue(!CATALOG.lights(type).isBlank(), "Say in " + ActionCatalog.FILE + " when the light of " + type + " is on");
            }
        }
    }

    @Test
    void aFormulaThatCannotBeWorkedOutIsRefused() throws Exception {
        var sut = catalog();
        sut.complete(json("{'_type':'homeassistant.value','formula':'floor(255*x^2+0.5)'}"), CommandKind.dial);
        var wrong = json("{'_type':'homeassistant.value','formula':'round(255*x)'}");
        assertTrue(assertThrows(AgentException.class, () -> sut.complete(wrong, CommandKind.dial)).getMessage().contains("round"));
    }
}
