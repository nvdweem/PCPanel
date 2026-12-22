package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.commands.curve.Curves;
import com.getpcpanel.integration.device.command.CommandBrightness;
import com.getpcpanel.profile.dto.KnobSetting;

@DisplayName("Steps on an action with a level")
class DialStepsTest {
    /** Each test its own device, as the levels set by steps are kept per control. */
    private String serial = "";

    @BeforeEach
    void newDevice() {
        serial = UUID.randomUUID().toString();
    }

    private DialValue steps(int ticks) {
        var setting = new KnobSetting();
        return new DialValue(new DialValueCalculator(setting, Curves.resolve(setting.getCurve(), null)), 200, new DialSteps(serial, 3, ticks));
    }

    private static float round(float v) {
        return Math.round(v * 1000) / 1000f;
    }

    @Test
    @DisplayName("an action that cannot read its level starts at the bottom and goes on from the level it set")
    void startsAtTheBottom() {
        var brightness = new CommandBrightness(new DialCommandParams(false, null, null, 5));
        assertEquals(0.05f, round(steps(1).getValue(brightness, 0, 1)));
        assertEquals(0.15f, round(steps(2).getValue(brightness, 0, 1)));
        assertEquals(0f, round(steps(-10).getValue(brightness, 0, 1)), "it stops at the bottom");
        assertEquals(15f, round(steps(3).getValue(brightness, 0, 100)), "in the range the action asks for");
    }

    @Test
    @DisplayName("the change per step is 2% unless the action has its own, and inverted turns it the other way")
    void stepAndInvert() {
        var plain = new CommandBrightness(new DialCommandParams(false, null, null));
        assertEquals(0.04f, round(steps(2).getValue(plain, 0, 1)));
        var inverted = new Readable(0.5f, new DialCommandParams(true, null, null, 10));
        assertEquals(0.4f, round(steps(1).getValue(inverted, 0, 1)));
    }

    @Test
    @DisplayName("an action that reads its level steps from it, and from the level it set while the read-back lags")
    void fromTheLevelReadBack() {
        var volume = new Readable(0.5f, new DialCommandParams(false, null, null, 2));
        assertEquals(0.52f, round(steps(1).getValue(volume, 0, 1)));
        volume.level = 0.5f; // the set has not shown up yet
        assertEquals(0.54f, round(steps(1).getValue(volume, 0, 1)));
    }

    @Test
    @DisplayName("one reading gives an action one level, however often it asks")
    void oneLevelPerReading() {
        var brightness = new CommandBrightness(new DialCommandParams(false, null, null, 5));
        var reading = steps(1);
        assertEquals(0.05f, round(reading.getValue(brightness, 0, 1)));
        assertEquals(0.05f, round(reading.getValue(brightness, 0, 1)));
    }

    @Test
    @DisplayName("steps that came in before the actions ran add up")
    void stepsAddUp() {
        assertEquals(5, steps(2).plusTicks(3).ticks());
    }

    private static final class Readable extends Command implements DialAction, LevelReadable {
        private final DialCommandParams params;
        float level;

        Readable(float level, DialCommandParams params) {
            this.level = level;
            this.params = params;
        }

        @Override
        public void execute(DialActionParameters context) {
        }

        @Override
        @Nullable
        public DialCommandParams getDialParams() {
            return params;
        }

        @Override
        @Nullable
        public Float readLevel() {
            return level;
        }

        @Override
        public String buildLabel() {
            return "readable";
        }
    }
}
