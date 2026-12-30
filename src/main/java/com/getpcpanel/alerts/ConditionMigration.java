package com.getpcpanel.alerts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;

/**
 * Moves what a profile saved apart into its controls' lists of conditions, without a light looking any different: a
 * knob's or slider's muted color becomes its "Is muted" line, switched off where there was none, and a light's
 * template the conditions it consists of. A profile is done once; a new one starts out done, with every "Is muted" on.
 */
public final class ConditionMigration {
    private ConditionMigration() {
    }

    /** Moves everything; returns whether anything changed. */
    public static boolean move(Save save) {
        var changed = false;
        for (var device : save.getDevices().values()) {
            var base = device.getProfiles().stream().filter(Profile::isBaseLayer).findFirst().orElse(null);
            for (var profile : device.getProfiles()) {
                changed |= move(profile, base == null || base == profile);
            }
        }
        return changed;
    }

    /**
     * Moves what {@code profile} holds. {@code alone} is whether it has no base layer under it: a control without a color
     * of its own takes the muted color of that, so nothing is written for it.
     */
    static boolean move(Profile profile, boolean alone) {
        if (profile.isConditionsMoved()) {
            return false;
        }
        profile.setConditionsMoved(true);
        var before = profile.getNotifications();
        var lists = new HashMap<>(before);
        var lighting = profile.getLightingConfig();
        if (lighting != null) {
            moveMuted(lighting, lists, alone);
        }
        moveLights(profile, lists);
        profile.setNotifications(lists);
        return !profile.getNotifications().equals(before);
    }

    private static void moveMuted(LightingConfig lighting, Map<String, List<NotificationAlert>> lists, boolean alone) {
        var knobs = lighting.knobConfigs();
        for (var i = 0; i < length(knobs); i++) {
            var c = knobs[i];
            if (c != null && (alone || c.getMode() != SINGLE_KNOB_MODE.NONE)) {
                add(lists, "knob:" + i, line(c.getMuteOverrideColor(), c.getMuteOverrideDeviceOrFollow()));
                c.setMuteOverrideColor(null);
                c.setMuteOverrideDeviceOrFollow(null);
            }
        }
        var sliders = lighting.sliderConfigs();
        for (var i = 0; i < length(sliders); i++) {
            var c = sliders[i];
            if (c != null && (alone || c.getMode() != SINGLE_SLIDER_MODE.NONE)) {
                add(lists, "slider:" + i, line(c.getMuteOverrideColor(), c.getMuteOverrideDeviceOrFollow()));
                c.setMuteOverrideColor(null);
                c.setMuteOverrideDeviceOrFollow(null);
            }
        }
    }

    private static int length(@Nullable Object[] array) {
        return array == null ? 0 : array.length;
    }

    private static NotificationAlert line(@Nullable String color, @Nullable String target) {
        var off = StringUtils.isBlank(color);
        var follows = StringUtils.isBlank(target) || LightingConfig.LEGACY_FOLLOW_TARGET.equals(target);
        return NotificationAlert.muted(off ? NotificationAlert.MUTED_COLOR : color, follows ? null : target, off, id());
    }

    /** Moves the templates of a profile's lights, which decided them instead of their action. */
    public static void moveLights(Profile profile) {
        var lists = new HashMap<>(profile.getNotifications());
        moveLights(profile, lists);
        profile.setNotifications(lists);
    }

    private static void moveLights(Profile profile, Map<String, List<NotificationAlert>> lists) {
        profile.getOutputData().forEach((index, setting) -> {
            if (StringUtils.isBlank(setting.getCondition())) {
                return;
            }
            var control = AlertService.TEMPLATE_CONTROL + index;
            var split = ConditionText.split(setting.getCondition());
            var moved = new ArrayList<>(lists.getOrDefault(control, List.of()));
            if (setting.getCondition().contains("{{")) {
                for (var branch : split.branches()) {
                    moved.add(NotificationAlert.builder().trigger(AlertTrigger.CONDITION).condition(branch.condition()).effect(branch.effect()).id(id()).build());
                }
                setting.setCondition(split.otherwise());
            }
            if (moved.stream().noneMatch(a -> a.trigger() == AlertTrigger.MUTED)) {
                moved.add(NotificationAlert.muted(NotificationAlert.MUTED_COLOR, null, true, id()));
            }
            lists.put(control, List.copyOf(moved));
        });
    }

    /**
     * Has light {@code index} decided by {@code condition} alone, a template or a fixed on, off, blink or pressed; blank gives it
     * back to its action. The notifications of the control stay.
     */
    public static void setLight(Profile profile, int index, @Nullable String condition) {
        var control = AlertService.TEMPLATE_CONTROL + index;
        var lists = new HashMap<>(profile.getNotifications());
        lists.put(control, lists.getOrDefault(control, List.of()).stream().filter(NotificationAlert::isNotification).toList());
        profile.setNotifications(lists);
        if (StringUtils.isNotBlank(condition) && profile.getOutputData().get(index) != null) {
            profile.getOutputData().get(index).setCondition(condition);
            moveLights(profile);
        }
    }

    /** The "Is muted" line of a control on {@code profile}, or the one it has by itself. */
    public static NotificationAlert mutedLine(Profile profile, String control) {
        return profile.notificationsOf(control).stream().filter(a -> a.trigger() == AlertTrigger.MUTED).findFirst()
                      .orElseGet(() -> NotificationAlert.muted(NotificationAlert.MUTED_COLOR, null, false, null));
    }

    /** Puts the muted colors that {@code lighting} carries in the lists of {@code profile}, as far as they say something else. */
    public static void takeMuted(Profile profile, LightingConfig lighting) {
        var lists = new HashMap<>(profile.getNotifications());
        for (var i = 0; i < length(lighting.knobConfigs()); i++) {
            var c = lighting.knobConfigs()[i];
            take(profile, lists, "knob:" + i, c.getMuteOverrideColor(), c.getMuteOverrideDeviceOrFollow());
            c.setMuteOverrideColor(null);
            c.setMuteOverrideDeviceOrFollow(null);
        }
        for (var i = 0; i < length(lighting.sliderConfigs()); i++) {
            var c = lighting.sliderConfigs()[i];
            take(profile, lists, "slider:" + i, c.getMuteOverrideColor(), c.getMuteOverrideDeviceOrFollow());
            c.setMuteOverrideColor(null);
            c.setMuteOverrideDeviceOrFollow(null);
        }
        profile.setNotifications(lists);
    }

    private static void take(Profile profile, Map<String, List<NotificationAlert>> lists, String control, @Nullable String color, @Nullable String target) {
        var now = mutedLine(profile, control);
        var off = StringUtils.isBlank(color);
        if (off == now.disabled() && (off || color.equalsIgnoreCase(now.color())) && StringUtils.trimToEmpty(target).equals(StringUtils.trimToEmpty(now.source()))) {
            return;
        }
        var next = now.toBuilder().disabled(off).color(off ? now.color() : color).source(StringUtils.trimToNull(target)).build();
        if (now.id() == null) {
            add(lists, control, next.withId(id()));
        } else {
            lists.put(control, lists.get(control).stream().map(a -> a == now ? next : a).toList());
        }
    }

    private static void add(Map<String, List<NotificationAlert>> lists, String control, NotificationAlert line) {
        var list = new ArrayList<>(lists.getOrDefault(control, List.of()));
        if (list.stream().noneMatch(a -> a.trigger() == AlertTrigger.MUTED)) {
            list.add(line);
        }
        lists.put(control, List.copyOf(list));
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }
}
