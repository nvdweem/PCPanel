package com.getpcpanel.commands;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.util.CdiHelper;

/**
 * Steps on an action that sends a value of its own: from the value read back where the action reads it, or else from
 * the value it sent last, by its change per step, between its lowest and highest value. An action that reads but has
 * received nothing yet sends nothing (one that is asked and gives no answer goes on from the value it sent last); one
 * that reads nothing starts at its lowest value, so nothing suddenly gets loud or bright. A value it sent wins for a
 * moment over the one read back, which can lag behind it, so turning on reads only after a pause. With wrap around, a
 * step past the highest value goes to the lowest, and one past the lowest to the highest.
 */
public final class ValueSteps {
    private static final Map<String, Sent> SENT = new ConcurrentHashMap<>();

    private ValueSteps() {
    }

    /** The value {@code ticks} steps move {@code output} to on control {@code knob} of {@code serial}, or null to send nothing. */
    @Nullable
    public static Double next(String serial, int knob, SteppedOutput output, int ticks) {
        var a = output.getMin() == null ? 0 : output.getMin();
        var b = output.getMax() == null ? 100 : output.getMax();
        var low = Math.min(a, b);
        var high = Math.max(a, b);
        var step = output.getStepValue() == null || output.getStepValue() <= 0 ? (high - low) / 50 : output.getStepValue();
        var invert = output instanceof DialAction action && action.isInvert();
        var key = sentKey(serial, knob, output);
        var now = System.currentTimeMillis();
        var sent = SENT.get(key);
        Double base = sent != null && now - sent.at() < DialSteps.READ_BACK_MS ? Double.valueOf(sent.value()) : null;
        var reading = output.readingKey();
        if (base == null && reading != null) {
            base = CdiHelper.getBean(StepReadings.class).read(reading);
            if (base == null && !output.noAnswerGoesOn()) {
                ActionReports.report("nothing was sent, as the current value isn't known (yet) where this action reads it: "
                                     + String.join(" ", reading.strip().split("\\s*\n\\s*")));
                return null;
            }
        }
        var change = ticks * step * (invert ? -1 : 1);
        double value;
        if (base == null && sent == null) {
            value = low;
        } else {
            var from = base == null ? sent.value() : base;
            value = Boolean.TRUE.equals(output.getWrap()) ? wrap(from, from + change, low, high) : from + change;
        }
        value = Math.clamp(value, low, high);
        SENT.put(key, new Sent(value, now));
        return value;
    }

    /** {@code to}, past an end: the end first, from there the other end. */
    private static double wrap(double from, double to, double low, double high) {
        if (to > high) {
            return from >= high ? low : high;
        }
        if (to < low) {
            return from <= low ? high : low;
        }
        return to;
    }

    /** The value last sent by steps to {@code target} from control {@code knob} of {@code serial}, or null. */
    @Nullable
    public static Double lastSent(String serial, int knob, String target) {
        var sent = SENT.get(serial + '|' + knob + '|' + target);
        return sent == null ? null : sent.value();
    }

    private static String sentKey(String serial, int knob, SteppedOutput output) {
        return serial + '|' + knob + '|' + output.sentKey();
    }

    private record Sent(double value, long at) {
    }
}
