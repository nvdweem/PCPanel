package com.getpcpanel.alerts;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig.SINGLE_LOGO_MODE;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;

/**
 * The lines that count for a control, in order of priority: those of every profile, those of its profile with "Is
 * muted" where it was put (last, on and red, when nobody touched it), then, when the profile says nothing of its own
 * about the control, the conditions of the base layer. While a panel shows whole-panel lighting only notifications count.
 */
public final class ControlConditions {
    /** What a control shows its lines with. */
    public enum Place {
        /** A colored light of a PCPanel. */
        COLOR,
        /** The logo, which no action belongs to. */
        LOGO,
        /** A light that is on or off. */
        LIGHT,
        /** An LED ring or a meter. */
        LEVEL,
        DISPLAY,
        /** A motor fader or a control that shows nothing. */
        NOTHING
    }

    private ControlConditions() {
    }

    static List<NotificationAlert> of(String serial, DeviceSave device, @Nullable Profile profile, @Nullable Profile base, String control) {
        var place = place(device, control);
        if (place == Place.NOTHING) {
            return List.of();
        }
        var result = new ArrayList<>(device.notificationsOf(control));
        if (profile == null) {
            return result;
        }
        var own = profile.notificationsOf(control);
        if ((place == Place.COLOR || place == Place.LOGO) && !perControl(profile)) {
            result.addAll(own);
            result.removeIf(a -> !a.isNotification());
            return result;
        }
        result.addAll(own);
        var inherited = base == null || base == profile || saysSomething(profile, control, place, own) ? List.<NotificationAlert>of()
                : base.notificationsOf(control).stream().filter(a -> !a.isNotification()).toList();
        if (!hasMuted(place)) {
            result.addAll(inherited);
            return result;
        }
        if (hasMutedLine(own)) {
            inherited.stream().filter(a -> a.trigger() != AlertTrigger.MUTED).forEach(result::add);
            return result;
        }
        result.addAll(inherited);
        // a light on its own follows its action without a list (FeedbackService)
        if (!hasMutedLine(inherited) && (place == Place.COLOR || !result.isEmpty())) {
            result.add(NotificationAlert.muted(NotificationAlert.MUTED_COLOR, null, false, mutedId(serial, control)));
        }
        return result;
    }

    /** The id of an "Is muted" line nobody touched, which is in no list. */
    public static String mutedId(String serial, String control) {
        return "muted|" + serial + "|" + control;
    }

    /** Whether a light follows its action: its "Is muted" line is not switched off. */
    public static boolean followsAction(Profile profile, @Nullable Profile base, int index) {
        var control = AlertService.TEMPLATE_CONTROL + index;
        var own = profile.notificationsOf(control);
        var from = hasMutedLine(own) || base == null || saysSomething(profile, control, Place.LIGHT, own) ? own : base.notificationsOf(control);
        return from.stream().noneMatch(a -> a.trigger() == AlertTrigger.MUTED && a.disabled());
    }

    private static boolean hasMutedLine(List<NotificationAlert> lines) {
        return lines.stream().anyMatch(a -> a.trigger() == AlertTrigger.MUTED);
    }

    private static boolean hasMuted(Place place) {
        return place == Place.COLOR || place == Place.LIGHT;
    }

    /** Whether the profile decides itself what the control shows, so the base layer has no say. */
    private static boolean saysSomething(Profile profile, String control, Place place, List<NotificationAlert> own) {
        if (place != Place.COLOR && place != Place.LOGO) {
            return profile.getOutputData().get(AlertService.templateIndex(control)) != null || own.stream().anyMatch(a -> !a.isNotification());
        }
        var lighting = profile.getLightingConfig();
        if ("logo".equals(control)) {
            return lighting.logoConfig() != null && lighting.logoConfig().getMode() != null && lighting.logoConfig().getMode() != SINGLE_LOGO_MODE.NONE;
        }
        var at = Integer.parseInt(control.substring(control.indexOf(':') + 1));
        if (control.startsWith("knob:")) {
            var c = at < length(lighting.knobConfigs()) ? lighting.knobConfigs()[at] : null;
            return c != null && c.getMode() != null && c.getMode() != SINGLE_KNOB_MODE.NONE;
        }
        var c = at < length(lighting.sliderConfigs()) ? lighting.sliderConfigs()[at] : null;
        return c != null && c.getMode() != null && c.getMode() != SINGLE_SLIDER_MODE.NONE;
    }

    static boolean perControl(Profile profile) {
        var lighting = profile.getLightingConfig();
        return lighting != null && lighting.lightingMode() == LightingMode.CUSTOM;
    }

    /** The controls with a colored light of their own that "Is muted" is about. */
    static List<String> coloredControls(Profile profile) {
        if (!perControl(profile)) {
            return List.of();
        }
        LightingConfig lighting = profile.getLightingConfig();
        var result = new ArrayList<String>();
        for (var i = 0; i < length(lighting.knobConfigs()); i++) {
            result.add("knob:" + i);
        }
        for (var i = 0; i < length(lighting.sliderConfigs()); i++) {
            result.add("slider:" + i);
        }
        return result;
    }

    static int length(@Nullable Object[] array) {
        return array == null ? 0 : array.length;
    }

    public static Place place(DeviceSave device, String control) {
        if ("logo".equals(control)) {
            return Place.LOGO;
        }
        var index = AlertService.templateIndex(control);
        if (index < 0) {
            return control.matches("(knob|slider):\\d+") ? Place.COLOR : Place.NOTHING;
        }
        var layout = device.getCapabilities() == null ? null : device.getCapabilities().layout();
        var kinds = layout == null ? List.<String>of() : layout.items().stream().filter(i -> i.index() == index).map(DeviceLayout.Item::kind).toList();
        if (kinds.contains("display") || kinds.contains("segmentDisplay")) {
            return Place.DISPLAY;
        }
        if (kinds.contains("fader")) {
            return Place.NOTHING;
        }
        return kinds.contains("knob") || kinds.contains("encoder") || kinds.contains("wheel") || kinds.contains("meter") ? Place.LEVEL : Place.LIGHT;
    }
}
