package com.getpcpanel.device.provider.maple;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.device.provider.maple.MapleProtocol.JitterFilter;
import com.getpcpanel.device.provider.maple.MapleProtocol.Kind;
import com.getpcpanel.device.provider.maple.MapleProtocol.Reading;

class MapleProtocolTest {
    @Test
    void parsesDialPositions() {
        assertEquals(new Reading(Kind.DIAL, 0, 50), MapleProtocol.parse("v0 50\r\n"));
        assertEquals(new Reading(Kind.DIAL, 3, 0), MapleProtocol.parse("v3 0"));
        assertEquals(new Reading(Kind.DIAL, 2, 100), MapleProtocol.parse("v2 100\n"));
    }

    @Test
    void parsesButtonsWithOneAsReleased() {
        var released = MapleProtocol.parse("b1 1\r\n");
        var pressed = MapleProtocol.parse("b1 0\r\n");
        assertEquals(new Reading(Kind.BUTTON, 1, 1), released);
        assertEquals(new Reading(Kind.BUTTON, 1, 0), pressed);
        assertFalse(released.pressed());
        assertTrue(pressed.pressed());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "\r\n", "v0", "v0 ", "v0 101", "b0 2", "v4 50", "x0 50", "v0  50", "v0 -1", "0|512|1023", "v10 5" })
    void rejectsAnythingElse(String line) {
        assertNull(MapleProtocol.parse(line));
    }

    @Test
    void rejectsNull() {
        assertNull(MapleProtocol.parse(null));
    }

    @Test
    void normalizesToTheCanonicalRange() {
        assertEquals(0, MapleProtocol.normalize(0));
        assertEquals(127, MapleProtocol.normalize(50));
        assertEquals(255, MapleProtocol.normalize(100));
    }

    @Test
    void jitterBetweenAdjacentValuesIsHeldBack() {
        var filter = new JitterFilter();
        assertTrue(filter.accept(61));
        for (var i = 0; i < 10; i++) {
            assertFalse(filter.accept(62));
            assertFalse(filter.accept(61));
        }
    }

    @Test
    void jitterAfterAMoveIsHeldBack() {
        var filter = new JitterFilter();
        filter.accept(40);
        assertTrue(filter.accept(42));
        assertTrue(filter.accept(43));
        for (var i = 0; i < 10; i++) {
            assertFalse(filter.accept(42), "a one-step reversal is jitter");
            assertFalse(filter.accept(43), "back at the passed value: nothing changed");
        }
    }

    @Test
    void aSlowSweepPassesEveryStepOnceMoving() {
        var filter = new JitterFilter();
        filter.accept(10);
        assertTrue(filter.accept(12));
        var passed = new ArrayList<Integer>();
        for (var v = 13; v <= 30; v++) {
            if (filter.accept(v)) {
                passed.add(v);
            }
        }
        assertEquals(18, passed.size(), "every step of a sweep in one direction passes");
    }

    @Test
    void reversingPassesAfterTwoSteps() {
        var filter = new JitterFilter();
        filter.accept(50);
        filter.accept(52);
        assertFalse(filter.accept(51));
        assertTrue(filter.accept(50));
        assertTrue(filter.accept(49), "continuing down passes every step");
    }

    @Test
    void theEndsOfTheRangeAlwaysPass() {
        var top = new JitterFilter();
        top.accept(99);
        assertTrue(top.accept(100));

        var bottom = new JitterFilter();
        bottom.accept(5);
        bottom.accept(1);
        assertTrue(bottom.accept(0));
        assertFalse(bottom.accept(1), "jitter off the bottom end is held back");
        assertFalse(bottom.accept(0));

        var fromRest = new JitterFilter();
        fromRest.accept(1);
        assertTrue(fromRest.accept(0));
    }
}
