package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.device.command.CommandBrightness;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.commands.curve.AmountCurve;
import com.getpcpanel.commands.curve.Curve;
import com.getpcpanel.commands.curve.Curves;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.util.Util;

class DialValueCalculatorTest {

    @Test
    void calcLineair() {
        var calculator = new DialValueCalculator(new KnobSetting(), Curve.LINEAR);
        for (var i = 0; i < 255; i++) {
            var result = Math.round(calculator.calcValue(null, i, 0, 100));
            var expected = Math.round(i / 2.55f);
            assertEquals(expected, result);
        }
    }

    @Test
    void calcUsingStartEnd() {
        var calculator = new DialValueCalculator(new KnobSetting(), Curve.LINEAR);
        var cmd = new CommandBrightness(new DialCommandParams(false, 25, 25));

        for (var i = 0; i < 255; i++) {
            var result = Math.round(calculator.calcValue(cmd, i, 0, 100));
            var position = Util.map(i, 0, 255, 0, 100);

            if (position < 25) {
                assertEquals(0, result);
            } else if (position > 75) {
                assertEquals(100, result);
            } else {
                var expected = Util.map(position, 25, 75, 0, 100);
                assertTrue(result > expected - 3 && result < expected + 3);
            }
        }
    }

    @Test
    void theCurveShapesTheValueBeforeTheTrimRangeScalesIt() {
        Curve constant = x -> 0.9;
        var untrimmed = new DialValueCalculator(new KnobSetting(), constant);
        var trimmed = new DialValueCalculator(new KnobSetting().setMaxTrim(50), constant);

        assertEquals(90f, untrimmed.calcValue(null, 128, 0, 100), 0.01f);
        assertEquals(45f, trimmed.calcValue(null, 128, 0, 100), 0.01f);
    }

    @Test
    void aNamedCurveGivesTheSameValuesAsItsShape() {
        var setting = new KnobSetting().setCurve(Curves.LOGARITHMIC_ID);
        var calculator = new DialValueCalculator(setting, Curves.resolve(setting.getCurve(), null));
        var shape = new AmountCurve(AmountCurve.LOG_AMOUNT);

        for (var i = 0; i <= 255; i++) {
            assertEquals((float) (shape.apply(i / 255d) * 100), calculator.calcValue(null, i, 0, 100), 0.01f, "at " + i);
        }
    }

    /** What the input-mapping graph draws: the window holds the whole curve, the outside holds an extreme. */
    @Test
    void theStartEndWindowFitsTheWholeCurveIntoItsPortionOfTheThrow() {
        var shape = new AmountCurve(AmountCurve.LOG_AMOUNT);
        var calculator = new DialValueCalculator(new KnobSetting(), shape);
        var cmd = new CommandBrightness(new DialCommandParams(false, 25, 25));
        var windowStart = Util.map(25, 0, 100, 0, 255);
        var windowEnd = Util.map(75, 0, 100, 0, 255);

        assertEquals(0f, calculator.calcValue(cmd, 63, 0, 100), 0.01f);
        assertEquals(100f, calculator.calcValue(cmd, 192, 0, 100), 0.01f);
        for (var raw = 64; raw <= 191; raw++) {
            var traveled = Util.map(raw, windowStart, windowEnd, 0, 255) / 255d;
            assertEquals((float) (shape.apply(traveled) * 100), calculator.calcValue(cmd, raw, 0, 100), 0.01f, "at " + raw);
        }
    }

    /** The other half of that graph: the window's flats are the raw extremes, the trim range is inside it. */
    @Test
    void outsideTheWindowTheExtremeIsWholeWhileInsideItTheTrimRangeApplies() {
        var calculator = new DialValueCalculator(new KnobSetting().setMinTrim(20).setMaxTrim(80), Curve.LINEAR);
        var cmd = new CommandBrightness(new DialCommandParams(false, 25, 25));

        assertEquals(0f, calculator.calcValue(cmd, 62, 0, 100), 0.01f);
        assertEquals(20f, calculator.calcValue(cmd, 63, 0, 100), 0.01f);
        assertEquals(80f, calculator.calcValue(cmd, 191, 0, 100), 0.01f);
        assertEquals(100f, calculator.calcValue(cmd, 192, 0, 100), 0.01f);
    }

    @Test
    void anUnknownCurveIdBehavesLinearlyRatherThanBreakingInput() {
        var setting = new KnobSetting().setCurve("deleted-by-the-user");
        var calculator = new DialValueCalculator(setting, Curves.resolve(setting.getCurve(), null));

        assertEquals(50f, calculator.calcValue(null, 128, 0, 100), 0.3f);
    }

    @Test
    void anActionsOwnCurveReplacesTheControls() {
        var own = action("own");
        var calculator = new DialValueCalculator(new KnobSetting(), x -> x * x, id -> "own".equals(id) ? x -> 1 - x : Curve.LINEAR);

        assertEquals(64, calculator.calcValue(own, 51, 0, 80), 0.01);
        assertEquals(3.2, calculator.calcValue(action(null), 51, 0, 80), 0.01);
        assertEquals(3.2, calculator.calcValue(action(" "), 51, 0, 80), 0.01);
        assertEquals(3.2, calculator.calcValue(null, 51, 0, 80), 0.01);
    }

    @Test
    void withoutALibraryAnActionsOwnCurveLeavesTheLevelAlone() {
        assertEquals(20, new DialValueCalculator(null, Curve.LINEAR).calcValue(action("own"), 51, 0, 100), 0.01);
    }

    @Test
    void whatIsShownGoesThroughTheFirstActionsCurveOnly() {
        var calculator = new DialValueCalculator(null, Curve.LINEAR, id -> x -> x / 2);
        var inverted = new CommandBrightness(new DialCommandParams(true, 25, 25, null, "own"));

        assertEquals(10, calculator.calcShown(new Commands(List.of(inverted, action(null)), null), 51, 0, 100), 0.01);
        assertEquals(20, calculator.calcShown(new Commands(List.of(action(null), inverted), null), 51, 0, 100), 0.01);
        assertEquals(20, calculator.calcShown(null, 51, 0, 100), 0.01);
    }

    private static CommandBrightness action(String curve) {
        return new CommandBrightness(new DialCommandParams(false, null, null, null, curve));
    }
}
