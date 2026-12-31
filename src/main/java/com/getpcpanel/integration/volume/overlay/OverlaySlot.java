package com.getpcpanel.integration.volume.overlay;

import java.util.function.Function;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.profile.dto.KnobSetting;

/**
 * Which of a control's action slots the overlay shows for, and the overlay icon, name and time the user set for that slot.
 * The control's own {@link KnobSetting#getOverlayIcon()}, {@link KnobSetting#getOverlayName()} and
 * {@link KnobSetting#getOverlaySeconds()} are the default for every
 * slot that has none of its own.
 */
enum OverlaySlot {
    TURN(KnobSetting::getTurnOverlayIcon, KnobSetting::getTurnOverlayName, KnobSetting::getTurnOverlaySeconds),
    PRESS(KnobSetting::getPressOverlayIcon, KnobSetting::getPressOverlayName, KnobSetting::getPressOverlaySeconds),
    DOUBLE_PRESS(KnobSetting::getDblPressOverlayIcon, KnobSetting::getDblPressOverlayName, KnobSetting::getDblPressOverlaySeconds),
    HOLD(KnobSetting::getHoldOverlayIcon, KnobSetting::getHoldOverlayName, KnobSetting::getHoldOverlaySeconds),
    RELEASE(KnobSetting::getReleaseOverlayIcon, KnobSetting::getReleaseOverlayName, KnobSetting::getReleaseOverlaySeconds);

    private final Function<KnobSetting, String> icon;
    private final Function<KnobSetting, String> name;
    private final Function<KnobSetting, Integer> seconds;

    OverlaySlot(Function<KnobSetting, String> icon, Function<KnobSetting, String> name, Function<KnobSetting, Integer> seconds) {
        this.icon = icon;
        this.name = name;
        this.seconds = seconds;
    }

    /** The slot's own icon, else the control's default; null when neither is set. */
    @Nullable
    static String icon(@Nullable KnobSetting setting, @Nullable OverlaySlot slot) {
        return pick(setting, slot == null ? null : slot.icon, KnobSetting::getOverlayIcon);
    }

    /** The slot's own name, else the control's default; null when neither is set. */
    @Nullable
    static String name(@Nullable KnobSetting setting, @Nullable OverlaySlot slot) {
        return pick(setting, slot == null ? null : slot.name, KnobSetting::getOverlayName);
    }

    /** The slot's own name; null without one. */
    @Nullable
    static String ownName(@Nullable KnobSetting setting, OverlaySlot slot) {
        return setting == null ? null : slot.name.apply(setting);
    }

    /** How long the overlay shows for the slot, 0 being not at all: its own seconds, else the control's default; null when neither is set. */
    @Nullable
    static Integer seconds(@Nullable KnobSetting setting, @Nullable OverlaySlot slot) {
        if (setting == null) {
            return null;
        }
        var own = slot == null ? null : slot.seconds.apply(setting);
        return own != null ? own : setting.getOverlaySeconds();
    }

    /** Whether the button slot has a name of its own, which shows the overlay for every press of it. */
    static boolean hasOwnName(@Nullable KnobSetting setting, @Nullable OverlaySlot slot) {
        return setting != null && slot != null && slot != TURN && StringUtils.isNotBlank(slot.name.apply(setting));
    }

    @Nullable
    private static String pick(@Nullable KnobSetting setting, @Nullable Function<KnobSetting, String> own, Function<KnobSetting, String> fallback) {
        if (setting == null) {
            return null;
        }
        var value = own == null ? null : own.apply(setting);
        return StringUtils.isNotBlank(value) ? value : fallback.apply(setting);
    }
}
