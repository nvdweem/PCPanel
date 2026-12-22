package com.getpcpanel.device.provider.midi.template;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Layout;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.MatchRule;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;

/**
 * Templates made for a device: an empty one named after it, and a control added at the next free spot (for the controls a
 * device learned before templates). Such controls sit four in a row on a canvas of 200 × 113 that gets taller when it is
 * full; a button has its name in it, a knob, fader, encoder or wheel has it below.
 */
public final class TemplateLearning {
    public static final double WIDTH = 200;
    public static final double HEIGHT = 113;
    private static final int PER_ROW = 4;
    private static final double LEFT = 12;
    private static final double CELL = 44;
    private static final double TOP = 17.5;
    private static final double ROW = 48;
    /** The part of a cell a learned control may take: its shape and the name below it. */
    private static final double CELL_HEIGHT = 36;
    private static final double BOTTOM = 11.5;
    private static final double KNOB = 17;
    private static final double BUTTON_W = 34;
    private static final double BUTTON_H = 17;
    private static final double FADER_W = 10;
    private static final double FADER_H = 34;

    private TemplateLearning() {
    }

    /** A new, empty template for the device on port {@code portName}, with a generated id. */
    public static MidiTemplate empty(String portName) {
        var name = StringUtils.defaultIfBlank(portName, "MIDI device").trim();
        return new MidiTemplate(MidiTemplate.FORMAT_VERSION, UUID.randomUUID().toString(), name, null, null, new MatchRule(name), List.of(),
                new Layout(WIDTH, HEIGHT, List.of()), null, null);
    }

    /** {@code template} with a {@code kind} control named {@code label} for {@code binding} at the next free spot. */
    public static MidiTemplate add(MidiTemplate template, ControlKind kind, InputBinding binding, String label) {
        var slot = freeSlot(template);
        var rect = rectIn(slot, kind);
        var controls = new ArrayList<>(template.controls());
        controls.add(new TemplateControl(freeId(template, idBase(binding)), kind, label, binding, List.of(), rect));
        var rows = slot / PER_ROW + 1;
        var height = Math.max(template.layout().height(), Math.max(HEIGHT, TOP + ROW * (rows - 1) + CELL_HEIGHT + BOTTOM));
        var layout = new Layout(template.layout().width(), height, template.layout().decorations());
        return with(template, controls, layout);
    }

    private static MidiTemplate with(MidiTemplate template, List<TemplateControl> controls, Layout layout) {
        return new MidiTemplate(template.formatVersion(), template.id(), template.name(), template.author(), template.description(),
                template.match(), controls, layout, template.setups(), template.mackieStrip());
    }

    /** The first cell, four to a row, that no control or printed item lies in. */
    static int freeSlot(MidiTemplate template) {
        for (var slot = 0; ; slot++) {
            var cell = cell(slot);
            var taken = template.controls().stream().anyMatch(c -> overlaps(cell, c.rect()))
                        || template.layout().decorations().stream().anyMatch(d -> overlaps(cell, d.rect()));
            if (!taken) {
                return slot;
            }
        }
    }

    private static Rect cell(int slot) {
        return new Rect(LEFT + CELL * (slot % PER_ROW), TOP + ROW * (slot / PER_ROW), CELL, CELL_HEIGHT, null);
    }

    private static Rect rectIn(int slot, ControlKind kind) {
        var cell = cell(slot);
        var cx = cell.x() + CELL / 2;
        return switch (kind) {
            case button, touch, pad -> new Rect(cx - BUTTON_W / 2, cell.y(), BUTTON_W, BUTTON_H, null);
            case fader -> new Rect(cx - FADER_W / 2, cell.y(), FADER_W, FADER_H, null);
            default -> new Rect(cx - KNOB / 2, cell.y(), KNOB, KNOB, null);
        };
    }

    private static boolean overlaps(Rect a, Rect b) {
        return a.x() < b.x() + b.w() && b.x() < a.x() + a.w() && a.y() < b.y() + b.h() && b.y() < a.y() + a.h();
    }

    /** A control's name as the device sends it: CC 7, Note 36, Pitch bend; with its channel when that is not the first. */
    static String label(InputBinding binding) {
        var name = switch (binding.type()) {
            case cc, cc14, ccButton -> "CC " + binding.number();
            case note -> "Note " + binding.number();
            case pitchBend -> "Pitch bend";
            case programChange -> "Program " + binding.number();
        };
        return binding.channel() == 0 ? name : name + " ch " + (binding.channel() + 1);
    }

    private static String idBase(InputBinding binding) {
        var base = switch (binding.type()) {
            case cc, cc14, ccButton -> "cc-" + binding.number();
            case note -> "note-" + binding.number();
            case pitchBend -> "pitch-bend";
            case programChange -> "program-" + binding.number();
        };
        return binding.channel() == 0 ? base : base + "-ch" + (binding.channel() + 1);
    }

    private static String freeId(MidiTemplate template, String base) {
        var taken = new HashSet<String>();
        template.controls().forEach(c -> taken.add(c.id()));
        if (!taken.contains(base)) {
            return base;
        }
        for (var i = 2; ; i++) {
            if (!taken.contains(base + "-" + i)) {
                return base + "-" + i;
            }
        }
    }
}
