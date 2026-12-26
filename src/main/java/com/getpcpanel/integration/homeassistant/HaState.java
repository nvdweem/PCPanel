package com.getpcpanel.integration.homeassistant;

import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

/** What Home Assistant says about one entity: its state, such as {@code on}, and its attributes, such as {@code brightness}. */
public record HaState(String state, Map<String, Object> attributes) {
    private static final Set<String> ON = Set.of("on", "open", "opening", "playing", "home", "unlocked", "active");
    /** The brightness in %, which actions can set but Home Assistant only gives as 0 to 255. */
    private static final String BRIGHTNESS_PERCENT = "brightness_pct";
    private static final double FULL_BRIGHTNESS = 255;

    public boolean on() {
        return ON.contains(state);
    }

    /** The state, or {@code attribute} when it is filled in, as a number; null when it is not one. What is off has no attributes and counts as 0. */
    @Nullable
    public Double number(@Nullable String attribute) {
        if (attribute == null || attribute.isBlank()) {
            return number((Object) state);
        }
        var value = number(attributes.get(attribute));
        if (value == null && BRIGHTNESS_PERCENT.equals(attribute)) {
            var brightness = number(attributes.get("brightness"));
            value = brightness == null ? null : (double) Math.round(brightness * 100 / FULL_BRIGHTNESS);
        }
        return value == null && "off".equals(state) ? Double.valueOf(0) : value;
    }

    /** How far up it is, 0 to 100: a light's brightness, a fan's speed, a volume, how far a cover is open; null for anything else. */
    @Nullable
    public Long percent() {
        for (var attribute : new String[] { BRIGHTNESS_PERCENT, "percentage", "current_position" }) {
            if (attributes.containsKey(BRIGHTNESS_PERCENT.equals(attribute) ? "brightness" : attribute)) {
                var value = number(attribute);
                return value == null ? null : Math.round(value);
            }
        }
        var volume = number("volume_level");
        return attributes.containsKey("volume_level") && volume != null ? Math.round(volume * 100) : null;
    }

    @Nullable
    private static Double number(@Nullable Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            var parsed = value instanceof String text ? Double.valueOf(text.strip()) : null;
            return parsed == null || !Double.isFinite(parsed) ? null : parsed;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
