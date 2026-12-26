package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FocusFailuresTest {
    private static final long LATER = FocusFailures.PERSISTS_NANOS;
    private FocusFailures sut;

    @BeforeEach
    void setUp() {
        sut = new FocusFailures();
    }

    @Test
    void failuresThatPersistAreToldOnce() {
        assertFalse(sut.failed(0));
        assertFalse(sut.failed(LATER - 1));
        assertTrue(sut.failed(LATER));
        assertFalse(sut.failed(3 * LATER));
    }

    @Test
    void aDesktopWhereItWorkedIsNeverCalledUnsupported() {
        sut.resolved();

        assertFalse(sut.failed(0));
        assertFalse(sut.failed(LATER));
    }

    @Test
    void anAnswerWithoutAWindowStartsTheWaitAgain() {
        sut.failed(0);
        sut.inconclusive();

        assertFalse(sut.failed(LATER));
        assertTrue(sut.failed(2 * LATER));
    }
}
