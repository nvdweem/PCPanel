package com.getpcpanel.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import net.objecthunter.exp4j.ExpressionBuilder;

/**
 * Maps a normalized dial position (0..1) to a target number and substitutes it for the
 * <code>{{ value }}</code> token in user-supplied templates (HTTP url/headers/body, MQTT payload, …).
 *
 * <p>The number is either a linear interpolation between {@code min} and {@code max}, or the result of
 * an {@code exp4j} {@code formula} with the variable {@code x} bound to the 0..1 position. This mirrors
 * the Home Assistant value command so every value-driven output behaves identically.
 */
public final class ValueInterpolator {
    /** Matches {@code {{ value }}} with any inner whitespace. */
    private static final Pattern VALUE_TOKEN = Pattern.compile("\\{\\{\\s*value\\s*}}");

    /** As fine as a control's own positions. */
    private static final int POSITIONS = 255;

    private ValueInterpolator() {
    }

    /**
     * Translate the 0..1 position {@code x} via {@code formula} (variable {@code x}) or linearly between min/max. Not a
     * finite number where the formula has no outcome, such as {@code log(x)} or {@code 1/x} at 0; that is not to be sent.
     */
    public static double translate(double x, @Nullable Double min, @Nullable Double max, @Nullable String formula) {
        if (StringUtils.isNotBlank(formula)) {
            try {
                return new ExpressionBuilder(formula).variable("x").build().setVariable("x", x).evaluate();
            } catch (ArithmeticException e) {
                return Double.NaN; // a division by zero at this position
            } catch (RuntimeException e) {
                // Fall through to the linear mapping rather than dropping the action on a typo'd formula.
                return linear(x, min, max);
            }
        }
        return linear(x, min, max);
    }

    /** The position (0..1) that {@link #translate} makes {@code value} of, or the closest one; null when every position gives the same. */
    @Nullable
    public static Double position(double value, @Nullable Double min, @Nullable Double max, @Nullable String formula) {
        var from = translate(0, min, max, formula);
        if (StringUtils.isBlank(formula)) {
            var range = translate(1, min, max, null) - from;
            return range == 0 ? null : Double.valueOf(Math.clamp((value - from) / range, 0, 1));
        }
        var best = 0;
        var closest = Double.MAX_VALUE;
        var varies = false;
        try {
            var expression = new ExpressionBuilder(formula).variable("x").build();
            for (var i = 0; i <= POSITIONS; i++) {
                var here = expression.setVariable("x", i / (double) POSITIONS).evaluate();
                varies |= here != from;
                if (Math.abs(here - value) < closest) {
                    closest = Math.abs(here - value);
                    best = i;
                }
            }
        } catch (RuntimeException e) {
            return position(value, min, max, null); // as translate does with a formula it can't work out
        }
        return varies ? Double.valueOf(best / (double) POSITIONS) : null;
    }

    /** What is wrong with {@code formula}, or null when it works; {@link #translate} goes on without one that doesn't. */
    @Nullable
    public static String problem(String formula) {
        try {
            new ExpressionBuilder(formula).variable("x").build().setVariable("x", 0.5).evaluate();
            return null;
        } catch (RuntimeException e) {
            return StringUtils.defaultIfBlank(e.getMessage(), "it can't be worked out");
        }
    }

    private static double linear(double x, @Nullable Double min, @Nullable Double max) {
        var lo = min == null ? 0d : min;
        var hi = max == null ? 100d : max;
        return lo + x * (hi - lo);
    }

    /** Whole numbers as integers (so {@code {{ value }}} renders "50" not "50.0"), else decimal. */
    public static String format(double value) {
        if (Double.isFinite(value) && value == Math.rint(value)) {
            return Long.toString((long) value);
        }
        return Double.toString(value);
    }

    /** Substitute every {@code {{ value }}} token in {@code template} with {@code value}; null-safe. */
    @Nullable
    public static String interpolate(@Nullable String template, double value) {
        if (template == null) {
            return null;
        }
        return VALUE_TOKEN.matcher(template).replaceAll(Matcher.quoteReplacement(format(value)));
    }
}
