package com.getpcpanel.device.provider.midi;

/**
 * Picks the one LED that shows a meter's level: it follows the average of the last moments, as a pointer would, and moves
 * only once that average is well past the LED's edge. The level itself jumps by several LEDs with every beat.
 */
final class SteadyLight {
    private static final double AVERAGE_NANOS = 500_000_000d;
    /** How far from the lit LED, in LEDs, the average has to be before another is lit; half an LED is its edge. */
    private static final double MOVES_AT = 0.75;

    private boolean dark = true;
    private double average;
    private long at;
    private long led;

    /** The LED (1–{@code count}) for {@code value} (0–255) at {@code now}, in nanoseconds; 0 for none, at once when silent. */
    int next(int value, int count, long now) {
        if (value <= 0) {
            dark = true;
            return 0;
        }
        var level = value * count / 255d;
        if (dark) {
            dark = false;
            average = level;
            led = Math.round(level);
        } else {
            average += (level - average) * (1 - Math.exp((at - now) / AVERAGE_NANOS));
            if (Math.abs(average - led) > MOVES_AT) {
                led = Math.round(average);
            }
        }
        at = now;
        return (int) Math.clamp(led, 0, count);
    }
}
