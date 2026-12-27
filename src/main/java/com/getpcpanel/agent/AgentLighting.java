package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.alerts.ConditionMigration;
import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.SensorLightConfig;
import com.getpcpanel.profile.dto.VisualizerConfig;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * A profile's lights as an agent reads and changes them: bytes from 0 to 255, on/off as true and false, and each light by
 * its name in {@code lights} (a control's id, {@code <slider>-label} or {@code logo}).
 */
@ApplicationScoped
public class AgentLighting {
    static final String LIGHTS = "lights";
    private static final String LABEL = "-label";
    private static final String LOGO = "logo";
    private static final String VISUALIZER = "visualizer";
    private static final String SENSOR = "sensor";
    private static final String MODE = "mode";

    @Inject ObjectMapper mapper;

    /** Where a light is in the stored lighting: the list, the place in it (-1: no list) and the group of its fields. */
    private record Light(String field, int index, String group) {
    }

    /** What this device's lights can be set to. */
    public List<String> modes(Place place) {
        return place.descriptor().globalLighting() == null ? List.of() : place.descriptor().globalLighting().supportedModes();
    }

    public List<String> names(Place place) {
        return List.copyOf(lights(place).keySet());
    }

    /** The name a colored light's list of conditions is kept under, by the light's name; the labels have none. */
    static Map<String, String> conditionKeys(Place place) {
        var result = new LinkedHashMap<String, String>();
        lights(place).forEach((name, light) -> {
            switch (light.field()) {
                case "knobConfigs" -> result.put(name, "knob:" + light.index());
                case "sliderConfigs" -> result.put(name, "slider:" + light.index());
                case "logoConfig" -> result.put(name, LOGO);
                default -> {
                }
            }
        });
        return result;
    }

    private static Map<String, Light> lights(Place place) {
        var result = new LinkedHashMap<String, Light>();
        if (place.descriptor().globalLighting() == null || !place.descriptor().globalLighting().supportedModes().contains(LightingMode.CUSTOM.name())) {
            return result;
        }
        var knobs = ofKind(place, AnalogKind.KNOB);
        for (var i = 0; i < knobs.size(); i++) {
            result.put(knobs.get(i).id(), new Light("knobConfigs", i, "light.knob"));
        }
        var sliders = ofKind(place, AnalogKind.SLIDER);
        for (var i = 0; i < sliders.size(); i++) {
            result.put(sliders.get(i).id(), new Light("sliderConfigs", i, "light.slider"));
            result.put(sliders.get(i).id() + LABEL, new Light("sliderLabelConfigs", i, "light.sliderLabel"));
        }
        if (place.descriptor().lightOutputs().stream().anyMatch(l -> LOGO.equals(l.id()))) {
            result.put(LOGO, new Light("logoConfig", -1, "light.logo"));
        }
        return result;
    }

    private static List<AnalogInputSpec> ofKind(Place place, AnalogKind kind) {
        return place.descriptor().analogInputs().stream().filter(a -> a.kind() == kind).toList();
    }

    /** The lights of a profile, as an agent sees and sends them. */
    public ObjectNode show(ActionCatalog catalog, Place place) {
        var stored = stored(place);
        var result = mapper.createObjectNode();
        if (place.descriptor().globalLighting() == null) {
            copyKnown(stored, only(catalog.group("lighting"), VISUALIZER), result);
            return result;
        }
        copyKnown(stored, catalog.group("lighting"), result);
        var lights = lights(place);
        if (!lights.isEmpty()) {
            var shown = result.putObject(LIGHTS);
            lights.forEach((name, light) -> copyKnown(at(stored, light), catalog.group(light.group()), shown.putObject(name)));
        }
        return result;
    }

    /** The lighting as it is stored, with the color of each control's "Is muted" line, which is kept in its list. */
    private ObjectNode stored(Place place) {
        ObjectNode result = mapper.valueToTree(place.profile().getLightingConfig());
        withMuted(place, result);
        return result;
    }

    private static void withMuted(Place place, ObjectNode lighting) {
        for (var kind : Map.of("knobConfigs", "knob:", "sliderConfigs", "slider:").entrySet()) {
            var list = lighting.path(kind.getKey());
            for (var i = 0; i < list.size(); i++) {
                if (list.get(i) instanceof ObjectNode light) {
                    var line = ConditionMigration.mutedLine(place.profile(), kind.getValue() + i);
                    light.put("muteOverrideColor", line.disabled() ? null : line.color());
                    light.put("muteOverrideDeviceOrFollow", line.source());
                }
            }
        }
    }

    private static Map<String, JsonNode> only(Map<String, JsonNode> fields, String name) {
        return Map.of(name, fields.get(name));
    }

    private static void copyKnown(JsonNode stored, Map<String, JsonNode> fields, ObjectNode target) {
        fields.forEach((name, field) -> {
            var value = stored.path(name);
            if (value.isMissingNode() || value.isNull()) {
                return;
            }
            switch (field.path("is").asText()) {
                case "byte" -> target.put(name, value.asInt() & 0xFF);
                case "flag" -> target.put(name, value.asInt() != 0);
                default -> target.set(name, value);
            }
        });
    }

    private static JsonNode at(JsonNode stored, Light light) {
        return light.index() < 0 ? stored.path(light.field()) : stored.path(light.field()).path(light.index());
    }

    /** The place's lighting with {@code patch} over it. Setting a single light makes each light its own ({@code CUSTOM}). */
    public LightingConfig patched(ActionCatalog catalog, Place place, ObjectNode patch, Consumer<String> checkCurve) {
        var known = catalog.group("lighting");
        if (place.descriptor().globalLighting() == null) {
            must(place.descriptor().layout() != null, "This device has no lights PCPanel sets");
            known = only(known, VISUALIZER);
        }
        var top = patch.deepCopy();
        var lightsPatch = top.remove(LIGHTS);
        catalog.check(top, known, "lighting");
        if (top.hasNonNull("lightingMode")) {
            must(modes(place).contains(top.get("lightingMode").asText()), "This device's lightingMode is one of " + String.join(", ", modes(place)));
        }
        if (top.hasNonNull("audioLevelCurve")) {
            checkCurve.accept(top.get("audioLevelCurve").asText());
        }

        var next = stored(place);
        apply(next, top, known);
        if (lightsPatch != null && !lightsPatch.isNull()) {
            var lights = lights(place);
            must(!lights.isEmpty(), "This device's lights can't be set one by one");
            must(lightsPatch.isObject(), "lights is an object with a light's name for each");
            must(!top.hasNonNull("lightingMode") || LightingMode.CUSTOM.name().equals(top.get("lightingMode").asText()), "lights are for lightingMode CUSTOM");
            makeRoom(next, lights.values());
            withMuted(place, next);
            var following = following(next);
            lightsPatch.fields().forEachRemaining(e -> {
                var light = lights.get(e.getKey());
                must(light != null, "There is no light '" + e.getKey() + "'; the lights are " + String.join(", ", lights.keySet()));
                catalog.check(e.getValue(), catalog.group(light.group()), "lights." + e.getKey());
                var target = (ObjectNode) at(next, light);
                apply(target, (ObjectNode) e.getValue(), catalog.group(light.group()));
                must(!"SENSOR".equals(target.path(MODE).asText()) || StringUtils.isNotBlank(target.path(SENSOR).path(SENSOR).asText()),
                        "lights." + e.getKey() + " needs a sensor; list_choices sensors gives them");
                if (e.getKey().endsWith(LABEL)) {
                    target.put("followSlider", false);
                    following.remove(Integer.valueOf(light.index()));
                }
            });
            following.forEach(slider -> follow(next, slider));
            visibleLogo(next.path("logoConfig"));
            next.put("lightingMode", LightingMode.CUSTOM.name());
        }
        try {
            return mapper.treeToValue(next, LightingConfig.class);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new AgentException("PCPanel can't read these lights: " + e.getMessage());
        }
    }

    private void apply(ObjectNode target, ObjectNode patch, Map<String, JsonNode> fields) {
        patch.fields().forEachRemaining(e -> {
            var name = e.getKey();
            var value = e.getValue();
            if (value.isNull()) {
                must(!MODE.equals(name) && !"lightingMode".equals(name), name + " can't be empty");
                target.remove(name);
                return;
            }
            switch (fields.get(name).path("is").asText()) {
                case "byte" -> target.put(name, value.asInt() > 127 ? value.asInt() - 256 : value.asInt());
                case "flag" -> target.put(name, value.asBoolean() ? 1 : 0);
                case SENSOR -> target.set(name, over(target.path(name), mapper.valueToTree(new SensorLightConfig()), (ObjectNode) value));
                case VISUALIZER -> target.set(name, over(target.path(name), mapper.valueToTree(VisualizerConfig.create()), (ObjectNode) value));
                default -> target.set(name, value);
            }
        });
    }

    /** {@code patch} over what is there, or over {@code fresh} when there is nothing yet. */
    private static ObjectNode over(JsonNode now, ObjectNode fresh, ObjectNode patch) {
        var result = now instanceof ObjectNode there ? there.deepCopy() : fresh;
        patch.fields().forEachRemaining(e -> {
            if (e.getValue().isNull()) {
                result.remove(e.getKey());
            } else {
                result.set(e.getKey(), e.getValue());
            }
        });
        return result;
    }

    /** Lighting that never was {@code CUSTOM} has no settings per light: those start off. */
    private void makeRoom(ObjectNode lighting, Iterable<Light> lights) {
        for (var light : lights) {
            if (light.index() < 0) {
                if (!lighting.path(light.field()).isObject()) {
                    lighting.putObject(light.field()).put(MODE, "NONE");
                }
                continue;
            }
            var list = lighting.path(light.field()) instanceof ArrayNode array ? array : lighting.putArray(light.field());
            while (list.size() <= light.index()) {
                list.addObject().put(MODE, "NONE");
            }
            if (!list.get(light.index()).isObject()) {
                list.set(light.index(), mapper.createObjectNode().put(MODE, "NONE"));
            }
        }
    }

    /** The sliders whose label is set to show what the slider shows. */
    private static List<Integer> following(ObjectNode lighting) {
        var result = new ArrayList<Integer>();
        var labels = lighting.path("sliderLabelConfigs");
        for (var i = 0; i < labels.size(); i++) {
            var label = labels.path(i);
            var slider = lighting.path("sliderConfigs").path(i);
            // a label saved without the choice follows when it shows what its slider does, as in the UI's editor
            var same = "SENSOR".equals(slider.path(MODE).asText())
                    ? "SENSOR".equals(label.path(MODE).asText()) && label.path(SENSOR).equals(slider.path(SENSOR))
                    : "STATIC".equals(label.path(MODE).asText()) && label.path("color").equals(slider.path("color1"));
            if (label.path("followSlider").isBoolean() ? label.path("followSlider").asBoolean() : same) {
                result.add(i);
            }
        }
        return result;
    }

    /** A label that follows its slider holds a copy of what the slider shows. */
    private static void follow(ObjectNode lighting, int index) {
        var slider = lighting.path("sliderConfigs").path(index);
        var label = (ObjectNode) lighting.path("sliderLabelConfigs").path(index);
        if ("SENSOR".equals(slider.path(MODE).asText())) {
            label.put(MODE, "SENSOR");
            label.set(SENSOR, slider.path(SENSOR).deepCopy());
        } else if (slider.path("color1").isTextual()) {
            label.put(MODE, "STATIC");
            label.set("color", slider.get("color1"));
        }
    }

    /** An animated logo without a brightness or speed stays dark. */
    private static void visibleLogo(JsonNode logo) {
        if (logo instanceof ObjectNode object && List.of("RAINBOW", "BREATH").contains(object.path(MODE).asText())) {
            if (object.path("brightness").asInt() == 0) {
                object.put("brightness", -1);
            }
            if (object.path("speed").asInt() == 0) {
                object.put("speed", 32);
            }
        }
    }

    private static void must(boolean right, String otherwise) {
        if (!right) {
            throw new AgentException(otherwise);
        }
    }
}
