package com.getpcpanel.profile.dto;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.Data;

@Data
public class SingleSliderLabelLightingConfig {
    private SINGLE_SLIDER_LABEL_MODE mode;

    private String color;
    private String muteOverrideDeviceOrFollow;
    private String muteOverrideColor;
    /** What a {@code SENSOR} light shows. */
    @javax.annotation.Nullable private SensorLightConfig sensor;
    /**
     * Whether the label follows its slider, holding a copy of what the slider shows that the editors keep in step. Only
     * the editors read it; {@code null} in a save from before it, where a copy equal to the slider counts as following.
     */
    @javax.annotation.Nullable private Boolean followSlider;

    /** The brightness (1–100) this light shows at instead of the panel's, see {@code SingleSliderLightingConfig}; never saved. */
    @JsonIgnore @javax.annotation.Nullable private Integer overrideBrightness;

    /** Whether the label shows what {@code slider} shows. */
    public boolean follows(SingleSliderLightingConfig slider) {
        if (followSlider != null) {
            return followSlider;
        }
        if (slider.getMode() == SingleSliderLightingConfig.SINGLE_SLIDER_MODE.SENSOR) {
            return mode == SINGLE_SLIDER_LABEL_MODE.SENSOR && java.util.Objects.equals(sensor, slider.getSensor());
        }
        if (mode == SINGLE_SLIDER_LABEL_MODE.NONE && slider.getMode() == SingleSliderLightingConfig.SINGLE_SLIDER_MODE.NONE) {
            return StringUtils.isBlank(muteOverrideColor); // neither has a color of its own
        }
        return mode == SINGLE_SLIDER_LABEL_MODE.STATIC && java.util.Objects.equals(color, slider.getColor1());
    }

    public SingleSliderLabelLightingConfig() {
        mode = SINGLE_SLIDER_LABEL_MODE.NONE;
    }

    public enum SINGLE_SLIDER_LABEL_MODE {
        /** Also what a mode from a newer version reads as, so its light is off rather than the file unreadable. */
        @JsonEnumDefaultValue
        NONE, STATIC, SENSOR
    }

    public void set(SingleSliderLabelLightingConfig c) {
        color = c.color;
        sensor = c.sensor == null ? null : c.sensor.copy();
        mode = c.mode;
        followSlider = c.followSlider;
    }
}
