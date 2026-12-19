package com.getpcpanel.device.provider.midi.template;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;

/** Checks a template before it is used; each problem is a sentence naming the control it is about. */
public final class MidiTemplateValidator {
    static final int MAX_PATTERN_LENGTH = 1024;
    /** The largest step a relative control may move per tick, so a wheel's wrap can be told from a turn. */
    static final int MAX_STEP = 32;
    private static final Pattern SYSEX_PATTERN = Pattern.compile("(?:\\s*(?:[0-9A-Fa-f]{2}|\\{text:\\d{1,3}}|\\{value7}))*\\s*");

    private MidiTemplateValidator() {
    }

    public static List<String> problems(MidiTemplate t) {
        var problems = new ArrayList<String>();
        if (t.formatVersion() != MidiTemplate.FORMAT_VERSION) {
            problems.add("Format version " + t.formatVersion() + " is not supported");
        }
        if (StringUtils.isBlank(t.id())) {
            problems.add("The template has no id");
        }
        if (StringUtils.isBlank(t.name())) {
            problems.add("The template has no name");
        }
        if (t.layout() == null || t.layout().width() <= 0 || t.layout().height() <= 0) {
            problems.add("The template has no layout size");
        }
        var ids = new HashSet<String>();
        var listening = new HashMap<String, String>();
        for (var control : t.controls()) {
            var name = "'" + control.id() + "'";
            if (StringUtils.isBlank(control.id())) {
                problems.add("A control has no id");
            } else if (!ids.add(control.id())) {
                problems.add("Control " + name + " is a duplicate id");
            }
            if (control.kind() == null) {
                problems.add("Control " + name + " has no kind");
                continue;
            }
            checkInput(control, name, problems);
            sources(control).forEach(source -> {
                var other = listening.putIfAbsent(source, name);
                if (other != null) {
                    problems.add("Control " + name + " listens to the same message as " + other);
                }
            });
            checkOutputs(control, name, problems);
            checkRect(t, control, name, problems);
        }
        return problems;
    }

    private static void checkInput(TemplateControl control, String name, List<String> problems) {
        var input = control.input();
        if (control.kind().outputOnly()) {
            if (input != null) {
                problems.add("Control " + name + " shows output and must have no input");
            }
            if (control.outputs().isEmpty()) {
                problems.add("Control " + name + " needs an output");
            }
            return;
        }
        if (input == null || input.type() == null) {
            problems.add("Control " + name + " has no input message");
            return;
        }
        if (input.channel() < 0 || input.channel() > 15) {
            problems.add("Control " + name + " has channel " + input.channel() + ", not 0–15");
        }
        if (input.number() < 0 || input.number() > 127) {
            problems.add("Control " + name + " has number " + input.number() + ", not 0–127");
        }
        if (input.step() != null && (input.step() < 1 || input.step() > MAX_STEP)) {
            problems.add("Control " + name + " has step " + input.step() + ", not 1–" + MAX_STEP);
        }
        if (control.kind().relative() && input.encoding() == null) {
            problems.add("Control " + name + " turns endlessly and needs a relative encoding");
        } else if (!control.kind().relative() && input.encoding() != null) {
            problems.add("Control " + name + " is not relative and must have no encoding");
        }
    }

    private static void checkOutputs(TemplateControl control, String name, List<String> problems) {
        for (var output : control.outputs()) {
            if (output.recipe() == null) {
                problems.add("Control " + name + " has an output without a recipe");
                continue;
            }
            if (output.recipe() == OutputRecipe.sameAsInput && control.input() == null) {
                problems.add("Control " + name + " repeats its input but has none");
            }
            if (output.recipe() == OutputRecipe.sysex) {
                var pattern = output.pattern();
                if (pattern == null || pattern.length() > MAX_PATTERN_LENGTH || !SYSEX_PATTERN.matcher(pattern).matches()) {
                    problems.add("Control " + name + " has a SysEx pattern that is not hex bytes and {text:N}/{value7} slots");
                } else if (!wholeSysex(pattern)) {
                    problems.add("Control " + name + " has a SysEx pattern that must start with F0, end with F7 and hold bytes up to 7F between them");
                }
            }
            if (output.channel() != null && (output.channel() < 0 || output.channel() > 15)) {
                problems.add("Control " + name + " has an output channel " + output.channel() + ", not 0–15");
            }
            if (output.number() != null && (output.number() < 0 || output.number() > 127)) {
                problems.add("Control " + name + " has an output number " + output.number() + ", not 0–127");
            }
            for (var value : new Integer[] { output.on(), output.off(), output.blink(), output.deviceId() }) {
                if (value != null && (value < 0 || value > 127)) {
                    problems.add("Control " + name + " has an output value " + value + ", not 0–127");
                }
            }
            for (var value : new Integer[] { output.line(), output.offset(), output.width() }) {
                if (value != null && (value < 0 || value > 255)) {
                    problems.add("Control " + name + " has a display position " + value + ", not 0–255");
                }
            }
        }
    }

    /** The messages a control's input listens to ({@code cc:0:7}); a 14-bit control change also takes its fine-part number. */
    private static List<String> sources(TemplateControl control) {
        var input = control.input();
        if (input == null || input.type() == null || control.kind().outputOnly()) {
            return List.of();
        }
        return switch (input.type()) {
            case cc, ccButton -> List.of("cc:" + input.channel() + ":" + input.number());
            case cc14 -> List.of("cc:" + input.channel() + ":" + input.number(), "cc:" + input.channel() + ":" + (input.number() + 32));
            case note -> List.of("note:" + input.channel() + ":" + input.number());
            case pitchBend -> List.of("pb:" + input.channel());
            case programChange -> List.of("pc:" + input.channel() + ":" + input.number());
        };
    }

    private static boolean wholeSysex(String pattern) {
        var bytes = Arrays.stream(pattern.trim().split("\\s+")).filter(b -> b.matches("[0-9A-Fa-f]{2}")).map(b -> Integer.parseInt(b, 16)).toList();
        var tokens = pattern.trim().split("\\s+");
        if (tokens.length < 2 || !tokens[0].equalsIgnoreCase("F0") || !tokens[tokens.length - 1].equalsIgnoreCase("F7")) {
            return false;
        }
        return bytes.subList(1, bytes.size() - 1).stream().allMatch(b -> b <= 0x7F);
    }

    private static void checkRect(MidiTemplate t, TemplateControl control, String name, List<String> problems) {
        var r = control.rect();
        if (r == null || r.w() <= 0 || r.h() <= 0) {
            problems.add("Control " + name + " has no size");
            return;
        }
        if (t.layout() != null && (r.x() < 0 || r.y() < 0 || r.x() + r.w() > t.layout().width() || r.y() + r.h() > t.layout().height())) {
            problems.add("Control " + name + " lies outside the layout");
        }
    }
}
