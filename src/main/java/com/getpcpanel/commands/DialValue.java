package com.getpcpanel.commands;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.curve.Curve;
import com.getpcpanel.profile.dto.KnobSetting;

/**
 * A control's reading as its actions receive it. {@code value} is the raw 0..255 position; a control that sends steps
 * (a jog wheel, a relative encoder) also carries the steps it turned, and an action with a level then moves its own
 * level by those steps ({@link DialSteps}) instead of following the position.
 */
public record DialValue(
        DialValueCalculator settings,
        int value,
        @JsonIgnore @Nullable DialSteps steps
) {
    public DialValue(DialValueCalculator settings, int value) {
        this(settings, value, null);
    }

    public DialValue(@Nullable KnobSetting settings, Curve curve, int value) {
        this(new DialValueCalculator(settings, curve), value, null);
    }

    /** The steps the control turned (negative downwards), or null for a control with a position. */
    @JsonIgnore
    @Nullable
    public Integer ticks() {
        return steps == null ? null : steps.ticks();
    }

    /** This reading with {@code more} steps added, for steps that came in before the actions ran. */
    public DialValue plusTicks(int more) {
        return steps == null ? this : new DialValue(settings, value, steps.plus(more));
    }

    /**
     * For a control that sends steps: the level (0..1) its steps move the first of {@code commands} with a level to,
     * which is what it shows rather than its position; null for a control with a position, or without such an action.
     */
    @Nullable
    public Float stepLevel(@Nullable Commands commands) {
        if (steps == null || commands == null) {
            return null;
        }
        for (var cmd : commands.getCommands()) {
            var level = steps.level(cmd);
            if (level != null) {
                return level;
            }
        }
        return null;
    }

    @SuppressWarnings("NumericCastThatLosesPrecision")
    public int getValue(@Nullable Command cmd) {
        return (int) getValue(cmd, 0f, 100f);
    }

    public float getValue(@Nullable Command cmd, float min, float max) {
        if (steps != null) {
            var level = steps.level(cmd);
            if (level != null) {
                return min + level * (max - min);
            }
        }
        return settings.calcValue(cmd, value, min, max);
    }

    /** The control's level as the overlay and templates show it while it runs {@code commands}; see {@link DialValueCalculator#calcShown}. */
    public float shown(@Nullable Commands commands, float min, float max) {
        return settings.calcShown(commands, value, min, max);
    }
}
