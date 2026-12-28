package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.curve.AmountCurve;

class VolumeMuteTest {
    @Test
    void theTwoSwitchesMakeThreeChoices() {
        assertEquals(VolumeMute.leaveAlone, VolumeMute.of(false, false));
        assertEquals(VolumeMute.unmuteOnChange, VolumeMute.of(true, false));
        assertEquals(VolumeMute.muteAtZero, VolumeMute.of(true, true));
        assertEquals(VolumeMute.muteAtZero, VolumeMute.of(false, true), "muting at 0 always unmutes above it");
    }

    @Test
    void mutesAtZeroAndUnmutesAboveIt() {
        assertTrue(VolumeMute.muteAtZero.mutedAt(0f));
        assertTrue(VolumeMute.muteAtZero.mutedAt(0.0004f));
        assertFalse(VolumeMute.muteAtZero.mutedAt(0.004f));
        assertFalse(VolumeMute.unmuteOnChange.mutedAt(0f));
        assertNull(VolumeMute.leaveAlone.mutedAt(0f));
    }

    /** What a logarithmic control sets low in its travel counts as a level, not as 0. */
    @Test
    void withTheLogarithmicCurveOnlyTheEndOfTheTravelIsZero() {
        assertTrue(VolumeMute.muteAtZero.mutedAt((float) new AmountCurve(AmountCurve.LOG_AMOUNT).apply(1 / 255d)));
        assertFalse(VolumeMute.muteAtZero.mutedAt((float) new AmountCurve(AmountCurve.LOG_AMOUNT).apply(0.02)));
    }

    @Test
    void restoringALevelMutesAtZeroButNeverUnmutes() {
        assertTrue(VolumeMute.muteAtZero.mutedAt(0f, true));
        assertNull(VolumeMute.muteAtZero.mutedAt(0.5f, true));
        assertNull(VolumeMute.unmuteOnChange.mutedAt(0.5f, true));
    }
}
