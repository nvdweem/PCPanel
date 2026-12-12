package com.getpcpanel.sensors;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.dto.SensorLightConfig;

class SensorLightServiceTest {
    private final SensorLightConfig light = new SensorLightConfig().setMin(30).setMax(70).setLow("#00FF00").setMid("#FFFF00").setHigh("#FF0000");

    @Test
    void blendsThroughTheMiddleColour() {
        assertEquals("#00FF00", SensorLightService.color(light, 30));
        assertEquals("#80FF00", SensorLightService.color(light, 40));
        assertEquals("#FFFF00", SensorLightService.color(light, 50));
        assertEquals("#FF8000", SensorLightService.color(light, 60));
        assertEquals("#FF0000", SensorLightService.color(light, 70));
    }

    @Test
    void clampsOutsideTheRange() {
        assertEquals("#00FF00", SensorLightService.color(light, -5));
        assertEquals("#FF0000", SensorLightService.color(light, 120));
    }

    @Test
    void aReversedRangeCountsDown() {
        assertEquals(0.25, SensorLightService.position(100, 20, 80));
        assertEquals(1.0, SensorLightService.position(100, 20, 10));
    }

    @Test
    void anEmptyRangeIsAThreshold() {
        assertEquals(0.0, SensorLightService.position(50, 50, 49));
        assertEquals(1.0, SensorLightService.position(50, 50, 50));
    }
}
