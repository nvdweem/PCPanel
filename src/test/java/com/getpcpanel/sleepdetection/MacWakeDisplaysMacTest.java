package com.getpcpanel.sleepdetection;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** Reads the real displays' sleep state; enable with {@code -Dpcpanel.mactest=true}. */
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.mactest", matches = "true")
class MacWakeDisplaysMacTest {
    @Test
    void theDisplaysOfARunningSessionAreAwake() {
        assertFalse(MacWakeDisplays.allDisplaysAsleep());
    }
}
