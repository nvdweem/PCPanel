package com.getpcpanel.profile.dto;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.Data;

@Data
public class SingleSliderLightingConfig {
    private SINGLE_SLIDER_MODE mode;
    private String color1;
    private String color2;
    private String muteOverrideDeviceOrFollow;
    private String muteOverrideColor;
    /** What an {@code AUDIO_LEVEL} light meters: blank follows the control (or the default output), else an audio-device name or {@code app:<exe>}. */
    @javax.annotation.Nullable private String audioLevelSource;
    /** What a {@code SENSOR} light shows. */
    @javax.annotation.Nullable private SensorLightConfig sensor;
    /**
     * The brightness (1–100) this light shows at instead of the panel's; null follows the panel. Only a colour override
     * sets it (a notification light with a brightness of its own), so it is never saved.
     */
    @JsonIgnore @javax.annotation.Nullable private Integer overrideBrightness;

    public SingleSliderLightingConfig() {
        mode = SINGLE_SLIDER_MODE.NONE;
    }

    public enum SINGLE_SLIDER_MODE {
        /** Also what a mode from a newer version reads as, so its light is off rather than the file unreadable. */
        @JsonEnumDefaultValue
        NONE, STATIC, STATIC_GRADIENT, VOLUME_GRADIENT, AUDIO_LEVEL, SENSOR
    }

    public void set(SingleSliderLightingConfig c) {
        color1 = c.color1;
        color2 = c.color2;
        muteOverrideColor = c.muteOverrideColor;
        muteOverrideDeviceOrFollow = c.muteOverrideDeviceOrFollow;
        audioLevelSource = c.audioLevelSource;
        sensor = c.sensor == null ? null : c.sensor.copy();
        overrideBrightness = c.overrideBrightness;
        mode = c.mode;
    }
}
