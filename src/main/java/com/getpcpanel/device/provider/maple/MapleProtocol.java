package com.getpcpanel.device.provider.maple;

import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.getpcpanel.util.Util;

/**
 * Pure, hardware-free implementation of the PCPanel Maple serial protocol (device -&gt; host only, 9600 baud).
 * The Maple has four dials, each a potentiometer with a push button, and writes one ASCII line per change:
 * <ul>
 *     <li>{@code v<dial> <0-100>} — a dial's position, e.g. {@code v0 50};</li>
 *     <li>{@code b<dial> <0|1>} — its button, where {@code 1} is released and {@code 0} pressed.</li>
 * </ul>
 * Lines end in CRLF. On connect the Maple reports every dial and button once, after that only changes.
 */
public final class MapleProtocol {
    public static final int DIAL_COUNT = 4;
    public static final int RAW_MAX = 100;
    public static final int NORMALIZED_MAX = 255;

    private static final Pattern LINE = Pattern.compile("^([vb])(\\d) (\\d{1,3})$");

    private MapleProtocol() {
    }

    /** One parsed line. {@code value} is 0-100 for a dial and 0/1 for a button. */
    public record Reading(Kind kind, int dial, int value) {
        public boolean pressed() {
            return kind == Kind.BUTTON && value == 0;
        }
    }

    public enum Kind {
        DIAL, BUTTON
    }

    /**
     * Parses one line, tolerating its line terminator and surrounding whitespace. Returns {@code null} for anything
     * that is not a Maple reading: garbage, a partial line, a dial index outside 0-3, a dial value above 100 or a
     * button value other than 0/1.
     */
    @Nullable
    public static Reading parse(@Nullable String line) {
        if (line == null) {
            return null;
        }
        var m = LINE.matcher(line.strip());
        if (!m.matches()) {
            return null;
        }
        var dial = Integer.parseInt(m.group(2));
        var value = Integer.parseInt(m.group(3));
        if (dial >= DIAL_COUNT) {
            return null;
        }
        if ("v".equals(m.group(1))) {
            return value <= RAW_MAX ? new Reading(Kind.DIAL, dial, value) : null;
        }
        return value <= 1 ? new Reading(Kind.BUTTON, dial, value) : null;
    }

    /** Scales a 0-100 dial position to the canonical 0-255 analog domain. */
    public static int normalize(int raw) {
        return Util.map(Math.clamp(raw, 0, RAW_MAX), 0, RAW_MAX, 0, NORMALIZED_MAX);
    }

    /**
     * Filters the Maple's jitter, where a dial resting between two positions alternates between adjacent values.
     * A change is passed on when it continues the dial's last direction or moves at least two steps; a one-step
     * reversal is held back. The ends of the range always pass, so a dial turned fully down or up reaches 0 or 100.
     * One instance per dial.
     */
    public static final class JitterFilter {
        private int last = -1;
        private int direction;

        /** Whether {@code value} should be passed on; the first value always is. */
        public boolean accept(int value) {
            if (last < 0) {
                last = value;
                return true;
            }
            var delta = value - last;
            if (delta == 0) {
                return false;
            }
            var step = Integer.signum(delta);
            var pass = Math.abs(delta) >= 2 || step == direction || value == 0 || value == RAW_MAX;
            if (pass) {
                last = value;
                direction = step;
            }
            return pass;
        }
    }
}
