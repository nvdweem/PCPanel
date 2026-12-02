package com.getpcpanel.integration.volume.choose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ChooseAppScrollTest {
    private static final float STEP = 0.10f;

    private static int raw(float position) {
        return Math.round(position * 255);
    }

    @Test
    void startsAtTheTopNearZero() {
        assertEquals(0, new ChooseAppScroll(3, 2, raw(0.05f), STEP).index());
    }

    @Test
    void startsAtTheBottomNearTheTop() {
        assertEquals(2, new ChooseAppScroll(3, 0, raw(0.95f), STEP).index());
    }

    @Test
    void startsOnTheCurrentAppInBetween() {
        assertEquals(1, new ChooseAppScroll(3, 1, raw(0.50f), STEP).index());
        assertEquals(0, new ChooseAppScroll(3, -1, raw(0.50f), STEP).index(), "no current app: the first row");
    }

    @Test
    void everyStepMovesOneRowAndTurningUpMovesDown() {
        var sut = new ChooseAppScroll(5, 2, raw(0.50f), STEP);
        assertFalse(sut.move(raw(0.55f)), "half a step is not a row");
        assertTrue(sut.move(raw(0.61f)));
        assertEquals(3, sut.index());
        sut.move(raw(0.39f));
        assertEquals(1, sut.index());
    }

    @Test
    void positionsStayTiedToTheirRows() {
        var sut = new ChooseAppScroll(3, 1, raw(0.50f), STEP);
        sut.move(raw(0.95f));
        assertEquals(2, sut.index(), "clamped at the last row");
        sut.move(raw(0.50f));
        assertEquals(1, sut.index(), "back where it started");
    }

    @Test
    void manyRowsShrinkTheStepSoTheLastRowIsReachable() {
        var sut = new ChooseAppScroll(30, 0, raw(0.50f), STEP);
        sut.move(255);
        assertEquals(29, sut.index());
    }

    @Test
    void aRebaseTiesTheNewRowToTheKnob() {
        var sut = new ChooseAppScroll(4, 0, raw(0.50f), STEP);
        sut.rebase(3, raw(0.50f));
        assertEquals(3, sut.index());
        sut.move(raw(0.39f));
        assertEquals(2, sut.index());
    }
}
