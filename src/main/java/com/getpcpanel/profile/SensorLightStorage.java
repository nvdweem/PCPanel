package com.getpcpanel.profile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * How a {@code SENSOR} light is spelled in the save file: as a {@code STATIC} light whose {@code sensor} object carries
 * {@code "active": true}. A PCPanel from before the Sensor mode cannot read an unknown mode (the whole file would fail
 * to load), but it ignores the {@code sensor} object and shows the light's static colour, so a save with sensor lights
 * still opens in an older version. Only the file uses this spelling; in memory and over the API the mode is
 * {@code SENSOR}.
 *
 * <p>Only a light config holds both a {@code mode} and a {@code sensor} object, so the whole document is walked
 * rather than its known paths: a light config anywhere (profiles, base layers) is converted.
 */
final class SensorLightStorage {
    static final String MODE = "mode";
    static final String SENSOR = "sensor";
    static final String ACTIVE = "active";

    private SensorLightStorage() {
    }

    /** Rewrites every {@code SENSOR} light into its file spelling, in place. */
    static void toFile(JsonNode node) {
        walk(node, true);
    }

    /** Rewrites every light in its file spelling back to {@code SENSOR}, in place. */
    static void fromFile(JsonNode node) {
        walk(node, false);
    }

    private static void walk(JsonNode node, boolean toFile) {
        if (node instanceof ObjectNode object) {
            convert(object, toFile);
        }
        node.forEach(child -> walk(child, toFile));
    }

    private static void convert(ObjectNode light, boolean toFile) {
        if (!(light.get(SENSOR) instanceof ObjectNode sensor)) {
            return;
        }
        var mode = light.path(MODE).asText("");
        if (toFile) {
            if ("SENSOR".equals(mode)) {
                light.put(MODE, "STATIC");
                sensor.put(ACTIVE, true);
            } else {
                sensor.remove(ACTIVE);
            }
        } else {
            if ("STATIC".equals(mode) && sensor.path(ACTIVE).asBoolean(false)) {
                light.put(MODE, "SENSOR");
            }
            sensor.remove(ACTIVE);
        }
    }
}
