package com.getpcpanel.device.provider.midi.virtual;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.RelativeEncoding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec;

import one.util.streamex.StreamEx;

/**
 * A template as a virtual device runs it. What a control sends and shows goes by its kind alone, whatever messages the
 * template has for it: a fader, knob, encoder or wheel has a level, a button, pad or light a light, a meter a level, and a
 * display text. The messages written here only say so to the codec and the descriptor; they are never sent.
 */
public final class VirtualTemplate {
    private static final int MIN_COLUMNS = 7;
    private static final int MAX_COLUMNS = 40;
    /** What HH:mm:ss takes. */
    private static final int TIME_DIGITS = 8;
    /** The least width, in heights, of a segment display that shows a whole time. */
    private static final double TIME_RATIO = 2;
    /** A digit's width in its height. */
    private static final double DIGIT_RATIO = 0.72;

    private VirtualTemplate() {
    }

    public static MidiTemplate of(MidiTemplate template) {
        return new MidiTemplate(template.formatVersion(), template.id(), template.name(), template.author(), template.description(), template.match(),
                StreamEx.of(template.controls()).map(VirtualTemplate::control).toList(), template.layout(), template.setups(), null);
    }

    private static TemplateControl control(TemplateControl c) {
        return new TemplateControl(c.id(), c.kind(), c.label(), input(c), outputs(c), c.rect(), c.icon(),
                c.takesPress() ? message(InputType.note, null, null) : null, c.hideLabel(), c.ringLeds(), c.buttonColor(), c.lightColor(), c.segments(),
                c.follows(), c.switchesTo(), c.worksIn(), c.inLight(), c.pressable());
    }

    @Nullable
    private static InputBinding input(TemplateControl c) {
        if (c.kind().outputOnly()) {
            return null;
        }
        if (c.kind().digital()) {
            return message(InputType.note, null, null);
        }
        return c.kind().relative() ? message(InputType.cc, RelativeEncoding.signMagnitude, c.input() == null ? null : c.input().step())
                : message(InputType.cc, null, null);
    }

    private static InputBinding message(InputType type, @Nullable RelativeEncoding encoding, @Nullable Integer step) {
        return new InputBinding(type, 0, 0, encoding, step, null);
    }

    private static List<OutputBinding> outputs(TemplateControl c) {
        return switch (c.kind()) {
            case fader, knob, encoder, wheel, meter -> List.of(output(OutputRecipe.ccValue, null, null, null));
            case button, pad, led -> List.of(output(OutputRecipe.noteLed, null, null, null));
            case touch -> List.of();
            case display -> MidiTemplateCodec.textLines(c) != null ? c.outputs() : List.of(output(OutputRecipe.sysex, null, lines(c.rect()), null));
            case segmentDisplay -> MidiTemplateCodec.textLines(c) != null ? c.outputs()
                    : List.of(output(OutputRecipe.mackieTimecode, digits(c.rect()), null, "HH:mm:ss"));
        };
    }

    private static OutputBinding output(OutputRecipe recipe, @Nullable Integer width, @Nullable String pattern, @Nullable String timeFormat) {
        return new OutputBinding(recipe, null, null, null, null, null, null, null, null, width, pattern, timeFormat);
    }

    /** Two lines of as many characters as fit: a character is about 0.6 times as wide as high, and a line takes half the display. */
    private static String lines(Rect rect) {
        var columns = Math.clamp((int) (rect.w() / Math.max(rect.h(), 0.01) * 2 / 0.6), MIN_COLUMNS, MAX_COLUMNS);
        return "F0 {text:" + columns + "} {text:" + columns + "} F7";
    }

    /** As many digits as fit, and room for the time where the display is wide enough to read it. */
    private static int digits(Rect rect) {
        var ratio = rect.w() / Math.max(rect.h(), 0.01);
        var fit = Math.clamp((int) Math.round(ratio / DIGIT_RATIO), 1, MAX_COLUMNS);
        return ratio >= TIME_RATIO ? Math.max(fit, TIME_DIGITS) : fit;
    }
}
