package com.getpcpanel.device.provider.pcpanel;

import java.io.IOException;
import java.util.List;

import javax.annotation.Nullable;

import one.util.streamex.StreamEx;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a PCPanel looks like: where each control is and how large, in the units of its size, as a MIDI template has it. Read from
 * the files the UI draws it from ({@code webui/src/app/devices/designs}), which are the only place that says so.
 */
public record PanelDesign(String id, float width, float height, List<Part> parts) {
    private static final class Designs {
        static final PanelDesign PRO = read("pcpanel-pro");
        static final PanelDesign MINI = read("pcpanel-mini");
    }

    public enum Kind {
        litKnob, litSlider, litLogo
    }

    /** One control; {@code labelRect} is where its name is, for one that has a name on it. */
    public record Part(String id, Kind kind, String label, Rect rect, @Nullable Rect labelRect) {
    }

    public record Rect(float x, float y, float w, float h) {
        public float middleX() {
            return x + w / 2;
        }

        public float middleY() {
            return y + h / 2;
        }

        public float bottom() {
            return y + h;
        }
    }

    /** The design of a device, by its kind; null for one that has none. */
    @Nullable
    public static PanelDesign of(@Nullable String deviceKindId) {
        return switch (deviceKindId) {
            case "PCPANEL_PRO" -> Designs.PRO;
            case "PCPANEL_MINI", "PCPANEL_RGB", "maple" -> Designs.MINI;
            case null, default -> null;
        };
    }

    public List<Part> parts(Kind kind) {
        return StreamEx.of(parts).filter(part -> part.kind() == kind).toList();
    }

    private static PanelDesign read(String id) {
        try (var json = PanelDesign.class.getResourceAsStream("/device-designs/" + id + ".json")) {
            var root = JsonMapper.builderWithJackson2Defaults().build().readTree(json);
            var layout = root.path("layout");
            var parts = StreamEx.of(root.path("controls").iterator()).map(PanelDesign::part).toList();
            return new PanelDesign(root.path("id").asString(""), number(layout, "width"), number(layout, "height"), parts);
        } catch (IOException | JacksonException e) {
            throw new IllegalStateException("No design " + id, e);
        }
    }

    private static Part part(JsonNode node) {
        var label = node.get("labelRect");
        return new Part(node.path("id").asString(""), Kind.valueOf(node.path("kind").asString("")), node.path("label").asString(""), rect(node.path("rect")),
                label == null ? null : rect(label));
    }

    private static Rect rect(JsonNode node) {
        return new Rect(number(node, "x"), number(node, "y"), number(node, "w"), number(node, "h"));
    }

    private static float number(JsonNode node, String name) {
        return (float) node.path(name).asDouble(0);
    }
}
