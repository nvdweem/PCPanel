package com.getpcpanel.device.provider.midi;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class SteadyLightTest {
    private static final long SAMPLE = 50_000_000L;

    private static int[] leds(SteadyLight sut, int from, int samples, IntUnaryOperator level) {
        return IntStream.range(from, from + samples).map(i -> sut.next(level.applyAsInt(i), 8, i * SAMPLE)).toArray();
    }

    @Test
    void aBeatDoesNotMoveIt() {
        var sut = new SteadyLight();
        IntUnaryOperator beat = i -> i % 10 < 3 ? 240 : 130; // twice a second, from the 4th LED to the 8th
        leds(sut, 0, 60, beat);

        assertEquals(1, IntStream.of(leds(sut, 60, 200, beat)).distinct().count());
    }

    @Test
    void itFollowsALevelThatChanges() {
        var sut = new SteadyLight();
        assertEquals(8, leds(sut, 0, 20, i -> 255)[19]);

        assertEquals(3, leds(sut, 20, 60, i -> 80)[59]);
    }

    @Test
    void silenceIsDarkAtOnceAndSoundShowsAtOnce() {
        var sut = new SteadyLight();
        leds(sut, 0, 20, i -> 255);

        assertEquals(0, sut.next(0, 8, 20 * SAMPLE));
        assertEquals(4, sut.next(128, 8, 21 * SAMPLE));
    }
}
