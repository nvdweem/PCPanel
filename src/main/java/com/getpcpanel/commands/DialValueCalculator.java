package com.getpcpanel.commands;

import static com.getpcpanel.util.Util.map;

import java.util.function.Function;

import javax.annotation.Nullable;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.commands.curve.Curve;
import com.getpcpanel.profile.dto.KnobSetting;

/**
 * Turns a raw analog reading into the value a command receives: the move start/end deadzones first, then
 * the response {@link Curve} (the action's own, else the control's), then the trim range, then invert.
 *
 * <p>The control's curve arrives already resolved, with the library an action's own curve is looked up in, so
 * every path through the dial engine reads the same library the user edits. Without a library every action gets the
 * given curve: a level set as it is stays that level.
 */
public class DialValueCalculator {
    private final Curve curve;
    @Nullable private final Function<String, Curve> library;
    private final int minTrim;
    private final int maxTrim;

    public DialValueCalculator(@Nullable KnobSetting setting, Curve curve) {
        this(setting, curve, null);
    }

    public DialValueCalculator(@Nullable KnobSetting setting, Curve curve, @Nullable Function<String, Curve> library) {
        this.curve = curve;
        this.library = library;
        if (setting == null) {
            minTrim = 0;
            maxTrim = 100;
        } else {
            minTrim = setting.getMinTrim();
            maxTrim = setting.getMaxTrim();
        }
    }

    public float calcValue(@Nullable Command cmd, int value, float min, float max) {
        return calcValue(paramsOf(cmd), value, min, max);
    }

    /**
     * What to show for a control running {@code commands}: its position through its trim range and the curve of its
     * first dial action, whatever part of the travel that action takes and in which direction.
     */
    public float calcShown(@Nullable Commands commands, int value, float min, float max) {
        var first = commands == null ? null : commands.getCommands().stream().filter(DialAction.class::isInstance).findFirst().orElse(null);
        return calcValue(new DialCommandParams(false, null, null, null, paramsOf(first).curve()), value, min, max);
    }

    private static DialCommandParams paramsOf(@Nullable Command cmd) {
        return cmd instanceof DialAction da && da.getDialParams() != null ? da.getDialParams() : DialCommandParams.DEFAULT;
    }

    private float calcValue(DialCommandParams cmdParams, int value, float min, float max) {
        var moveResult = attemptMoveValue(cmdParams, value, min, max);
        if (moveResult.returnImmediate) {
            return moveResult.newValue;
        }
        var proceedValue = moveResult.newValue;

        var calc = withAppliedCurve(curveFor(cmdParams), proceedValue);
        var minTrimValue = map(minTrim, 0, 100, min, max);
        var maxTrimValue = map(maxTrim, 0, 100, min, max);
        var trimmed = map(calc, 0, 255, minTrimValue, maxTrimValue);
        return cmdParams.invert() ? max - trimmed : trimmed;
    }

    private MoveResult attemptMoveValue(@Nullable DialCommandParams cmd, int value, float min, float max) {
        if (cmd == null) {
            cmd = DialCommandParams.DEFAULT;
        }
        var startMoved = map(cmd.moveStartNonNull(), 0, 100, 0, 255);
        var endMoved = map(100 - cmd.moveEndNonNull(), 0, 100, 0, 255);

        if (value < startMoved) {
            return new MoveResult(cmd.invert() ? max : min, true);
        }
        if (value > endMoved) {
            return new MoveResult(cmd.invert() ? min : max, true);
        }
        return new MoveResult(map(value, startMoved, endMoved, 0, 255), false);
    }

    private Curve curveFor(DialCommandParams params) {
        return library == null || params.curve() == null ? curve : library.apply(params.curve());
    }

    /** Curves work on 0..1, the dial engine on 0..255. */
    @SuppressWarnings("NumericCastThatLosesPrecision")
    private static float withAppliedCurve(Curve curve, float value) {
        return (float) (curve.apply(value / 255d) * 255d);
    }

    record MoveResult(float newValue, boolean returnImmediate) {
    }
}
