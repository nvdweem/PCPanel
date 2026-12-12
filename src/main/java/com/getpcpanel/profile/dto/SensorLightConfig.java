package com.getpcpanel.profile.dto;

import javax.annotation.Nullable;

import lombok.Data;

/**
 * A {@code SENSOR} light: which hardware sensor it shows and how. A reading at {@code min} shows {@code low}, halfway
 * {@code mid} and at {@code max} {@code high}, blending in between; {@code max} below {@code min} turns the scale
 * around.
 */
@Data
public class SensorLightConfig {
    /** A sensor id as {@code GET /api/sensors} lists it; blank shows nothing. */
    @Nullable private String sensor;
    private double min;
    private double max = 100;
    private String low = "#00FF00";
    private String mid = "#FFFF00";
    private String high = "#FF0000";

    public SensorLightConfig copy() {
        var c = new SensorLightConfig();
        c.sensor = sensor;
        c.min = min;
        c.max = max;
        c.low = low;
        c.mid = mid;
        c.high = high;
        return c;
    }
}
