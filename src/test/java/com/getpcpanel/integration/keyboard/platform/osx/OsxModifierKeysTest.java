package com.getpcpanel.integration.keyboard.platform.osx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;

class OsxModifierKeysTest {
    private static final int CONTROL_AND_OPTION = 0xC0000;

    private long flags;
    private long presses;
    private OsxModifierKeys keys;

    @BeforeEach
    void create() {
        flags = 0;
        presses = 7;
        keys = new OsxModifierKeys(() -> flags, () -> presses);
        keys.held();
    }

    @Test
    void aKeyThatGoesDownAlongWithTheModifiersCounts() {
        presses++;
        flags = CONTROL_AND_OPTION;
        assertEquals(Set.of(Modifier.CTRL, Modifier.ALT), keys.held());
        assertTrue(keys.otherKey());
        assertFalse(keys.otherKey());
    }

    @Test
    void whatWasTypedBeforeDoesNotCount() {
        presses++;
        keys.held();
        flags = CONTROL_AND_OPTION;
        keys.held();
        assertFalse(keys.otherKey());
    }

    @Test
    void aKeyJustBeforeTheModifiersCameUpCounts() {
        flags = CONTROL_AND_OPTION;
        keys.held();
        presses++;
        flags = 0;
        assertEquals(Set.of(), keys.held());
        assertTrue(keys.otherKey());
    }
}
