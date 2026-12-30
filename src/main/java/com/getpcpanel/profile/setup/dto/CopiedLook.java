package com.getpcpanel.profile.setup.dto;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig;

/**
 * What was copied of what a control shows: conditions and notifications, and what it shows otherwise, as an output's
 * setting or as the color of the kind of control it came from.
 *
 * @param kind what shows them, as the UI tells controls apart: color, onoff, display, level or meter
 */
public record CopiedLook(@Nullable String kind, List<NotificationAlert> lines, @Nullable OutputSetting output, @Nullable SingleKnobLightingConfig knob,
        @Nullable SingleSliderLightingConfig slider, @Nullable SingleSliderLabelLightingConfig sliderLabel, @Nullable SingleLogoLightingConfig logo) {
    public static final CopiedLook NONE = new CopiedLook(null, List.of(), null, null, null, null, null);

    public CopiedLook {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }
}
