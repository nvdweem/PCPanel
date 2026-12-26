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
    void positionsStayTiedToTheirRowsBeforeAnEnd() {
        var sut = new ChooseAppScroll(5, 2, raw(0.50f), STEP);
        sut.move(raw(0.61f));
        assertEquals(3, sut.index());
        sut.move(raw(0.50f));
        assertEquals(2, sut.index(), "back where it started");
    }

    @Test
    void reachingTheLastRowSpacesTheWayBackEvenly() {
        // 15 rows from row 2 at 70 %: the 12 rows below share the last 30 %, 2.5 % each
        var sut = new ChooseAppScroll(15, 2, raw(0.70f), STEP);
        sut.move(raw(0.98f));
        assertEquals(13, sut.index(), "packed: almost the last row at 98 %");
        sut.move(255);
        assertEquals(14, sut.index());
        // now tied at 100 %: the 14 rows above share it evenly, 7.1 % each
        sut.move(raw(0.92f));
        assertEquals(13, sut.index(), "one even step back is one row");
        sut.move(raw(0.85f));
        assertEquals(12, sut.index());
        sut.move(raw(0.45f));
        assertEquals(7, sut.index());
    }

    @Test
    void theEvenSpacingHoldsWhenTurningForwardAgain() {
        var sut = new ChooseAppScroll(15, 2, raw(0.70f), STEP);
        sut.move(255);
        sut.move(raw(0.85f));
        assertEquals(12, sut.index());
        sut.move(raw(0.90f));
        assertEquals(13, sut.index(), "the same even step going down again");
    }

    @Test
    void pushingPastAnEndMovesItsTieAlong() {
        var sut = new ChooseAppScroll(5, 2, raw(0.50f), STEP);
        sut.move(raw(0.30f));
        assertEquals(0, sut.index(), "the first row, reached at 30 %");
        sut.move(raw(0.05f));
        assertEquals(0, sut.index());
        sut.move(raw(0.16f));
        assertEquals(1, sut.index(), "one step from where the knob went, no dead zone back to 30 %");
    }

    @Test
    void manyRowsAfterAnEndShareTheTravelEvenly() {
        var sut = new ChooseAppScroll(30, 0, raw(0.50f), STEP);
        sut.move(0);
        assertEquals(0, sut.index());
        sut.move(255);
        assertEquals(29, sut.index(), "the whole travel reaches the last row");
        sut.move(raw(0.5f));
        assertEquals(15, sut.index(), "29 rows over 100 %: halfway is row 14 or 15");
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

    @Test
    void aControlThatSendsStepsMovesARowPerStepFromItsOwnApp() {
        var sut = ChooseAppScroll.stepping(4, 2, 1);
        assertEquals(2, sut.index());
        assertTrue(sut.step(1));
        assertFalse(sut.step(3), "stays on the last row");
        assertTrue(sut.step(-1), "and comes back from it at once");
        assertEquals(2, sut.index());
        sut.step(-9);
        assertEquals(0, sut.index());
        sut.rebase(3, 0);
        sut.step(-1);
        assertEquals(2, sut.index(), "goes on from a row chosen with the keyboard");
        assertEquals(0, ChooseAppScroll.stepping(4, -1, 1).index(), "no current app: the first row");
    }

    @Test
    void aFineWheelCanTakeMoreStepsPerRow() {
        var sut = ChooseAppScroll.stepping(4, 0, 10);
        assertFalse(sut.step(9));
        assertTrue(sut.step(1), "single readings add up to a row");
        assertEquals(1, sut.index());
        assertFalse(sut.step(-9));
        assertTrue(sut.step(-1));
        assertEquals(0, sut.index());
        sut.step(-35);
        assertTrue(sut.step(10), "steps past the end don't count when turning back");
        assertEquals(1, sut.index());
    }
}
