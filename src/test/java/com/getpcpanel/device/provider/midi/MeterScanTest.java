package com.getpcpanel.device.provider.midi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MeterScanTest {
    private List<Integer> sent;
    private List<Runnable> started;
    private MeterScan sut;

    @BeforeEach
    void setUp() {
        sent = new ArrayList<>();
        started = new ArrayList<>();
        sut = new MeterScan(messages -> messages.forEach(m -> sent.add((int) m[0])), started::add);
    }

    private static List<byte[]> leds(int... values) {
        var out = new ArrayList<byte[]>();
        for (var value : values) {
            out.add(new byte[] { (byte) value });
        }
        return out;
    }

    @Test
    void aBarsLedsAreLitInTurn() {
        sut.show("m", leds(1, 2, 3));
        for (var i = 0; i < 6; i++) {
            assertTrue(sut.next());
        }

        assertEquals(List.of(1, 2, 3, 1, 2, 3), sent);
    }

    @Test
    void aBarThatGrowsGoesOnWhereItWas() {
        sut.show("m", leds(1, 2, 3));
        sut.next();
        sut.next();
        sut.show("m", leds(1, 2, 3, 4));
        sut.next();
        sut.next();

        assertEquals(List.of(1, 2, 3, 4), sent);
    }

    @Test
    void oneLedOrNoneIsSentOnceAndEndsTheTurns() {
        sut.show("m", leds(1, 2));
        sut.show("m", leds(0));

        assertFalse(sut.next());
        assertEquals(List.of(0), sent);
    }

    @Test
    void oneThreadRunsUntilTheMetersAreDark() {
        sut.show("m", leds(1, 2));
        sut.show("m", leds(1, 2, 3));
        sut.show("n", leds(4, 5));
        assertEquals(1, started.size());

        sut.stop();
        started.getFirst().run();
        sut.show("m", leds(1, 2));

        assertEquals(2, started.size());
    }
}
