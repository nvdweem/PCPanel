package com.getpcpanel.commands.command;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.DialValue;

public interface DialAction {
    void execute(DialActionParameters context);

    default Runnable toRunnable(DialActionParameters context) {
        return () -> execute(context);
    }

    default boolean hasOverlay() {
        return true;
    }

    @Nullable
    DialCommandParams getDialParams();

    default boolean isInvert() {
        return getDialParams() != null && getDialParams().invert;
    }

    record DialActionParameters(String device, boolean initial, DialValue dial) {
    }

    /**
     * How an action takes the control's position: inverted, and with dead zones at the start and end of its travel.
     * {@code step} is the change per step (1–10 %) on a control that sends steps instead, such as a jog wheel.
     * {@code curve} is the id of the response curve this action uses in place of the control's; null follows the control.
     */
    record DialCommandParams(boolean invert, @Nullable Integer moveStart, @Nullable Integer moveEnd, @Nullable Integer step, @Nullable String curve) {
        public static final DialCommandParams DEFAULT = new DialCommandParams(false, null, null, null, null);
        public static final int DEFAULT_STEP = 2;

        public DialCommandParams {
            curve = StringUtils.trimToNull(curve);
        }

        public DialCommandParams(boolean invert, @Nullable Integer moveStart, @Nullable Integer moveEnd, @Nullable Integer step) {
            this(invert, moveStart, moveEnd, step, null);
        }

        public DialCommandParams(boolean invert, @Nullable Integer moveStart, @Nullable Integer moveEnd) {
            this(invert, moveStart, moveEnd, null, null);
        }

        public int stepNonNull() {
            return step == null ? DEFAULT_STEP : Math.clamp(step, 1, 10);
        }

        public int moveStartNonNull() {
            return moveStart == null ? 0 : moveStart;
        }

        public int moveEndNonNull() {
            return moveEnd == null ? 0 : moveEnd;
        }

        public DialCommandParams withInvert(Boolean newValue) {
            return new DialCommandParams(newValue, moveStart, moveEnd, step, curve);
        }
    }
}
