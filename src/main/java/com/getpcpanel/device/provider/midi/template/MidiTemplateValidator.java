package com.getpcpanel.device.provider.midi.template;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;

/** Checks a template before it is used; each problem is a sentence naming the control it is about. */
public final class MidiTemplateValidator {
    static final int MAX_PATTERN_LENGTH = 1024;
    /** The largest step a relative control may move per tick, so a wheel's wrap can be told from a turn. */
    static final int MAX_STEP = 32;
    /** A decoration picture's data URL, at most: the whole template must stay under the import limit. */
    static final int MAX_IMAGE_LENGTH = 96 * 1024;
    static final int MAX_DECORATIONS = 100;
    static final int MIN_RING_LEDS = 3;
    static final int MAX_RING_LEDS = 32;
    static final int MIN_METER_SEGMENTS = 2;
    static final int MAX_METER_SEGMENTS = 32;
    static final int MAX_DECORATION_TEXT = 64;
    /** A picture embedded in the template, never a link: a shared template must not load anything from elsewhere. */
    private static final Pattern IMAGE = Pattern.compile("data:image/(?:png|jpeg|webp|svg\\+xml);base64,[A-Za-z0-9+/]+={0,2}");
    private static final Pattern COLOR = Pattern.compile("#[0-9A-Fa-f]{6}");
    private static final Set<String> ALIGNS = Set.of("start", "center", "end");
    private static final Pattern TIME_FORMAT = Pattern.compile("[ .:-]{0,16}HH[ .:-]{0,4}mm(?:[ .:-]{0,4}ss)?[ .:-]{0,16}");
    private static final Pattern SYSEX_PATTERN = Pattern.compile("(?:\\s*(?:[0-9A-Fa-f]{2}|\\{text:\\d{1,3}}|\\{segments:\\d{1,2}}|\\{dots:[1-7]}|\\{value7}))*\\s*");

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
        if (t.mackieStrip() != null && (t.mackieStrip() < 0 || t.mackieStrip() >= MidiTemplateCodec.MACKIE_STRIPS)) {
            problems.add("The template keeps Mackie strip " + t.mackieStrip() + " selected, not 0–7");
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
            if (control.icon() != null && !control.icon().matches("[a-z0-9-]{1,32}")) {
                problems.add("Control " + name + " has an icon that is not an icon name");
            }
            var inLight = control.inLight();
            if (inLight != null && control.kind() != MidiTemplate.ControlKind.display && control.kind() != MidiTemplate.ControlKind.segmentDisplay) {
                problems.add("Control " + name + " has colors for the light theme, which only a display has");
            }
            for (var color : new String[] { control.buttonColor(), control.lightColor(), inLight == null ? null : inLight.background(),
                    inLight == null ? null : inLight.text() }) {
                if (color != null && !COLOR.matcher(color).matches()) {
                    problems.add("Control " + name + " has color '" + color + "', not #RRGGBB");
                }
            }
            if (control.ringLeds() != null) {
                var round = control.kind() == MidiTemplate.ControlKind.knob || control.kind() == MidiTemplate.ControlKind.encoder
                        || control.kind() == MidiTemplate.ControlKind.wheel;
                if (!round || control.ringLeds() < MIN_RING_LEDS || control.ringLeds() > MAX_RING_LEDS) {
                    problems.add("Control " + name + " has " + control.ringLeds() + " LEDs in a ring; a knob, encoder or wheel has "
                            + MIN_RING_LEDS + "–" + MAX_RING_LEDS);
                }
            }
            if (control.segments() != null && (control.kind() != MidiTemplate.ControlKind.meter
                    || control.segments() < MIN_METER_SEGMENTS || control.segments() > MAX_METER_SEGMENTS)) {
                problems.add("Control " + name + " has " + control.segments() + " segments; a meter has " + MIN_METER_SEGMENTS + "–" + MAX_METER_SEGMENTS);
            }
            if (control.follows() != null) {
                if (control.kind() != MidiTemplate.ControlKind.meter) {
                    problems.add("Control " + name + " follows another control, which only a meter does");
                } else if (t.controls().stream().noneMatch(c -> control.follows().equals(c.id()) && c != control)) {
                    problems.add("Control " + name + " follows '" + control.follows() + "', which is not a control of the template");
                }
            }
            checkInput(control, name, problems);
            checkPush(control, name, problems);
            sources(control).forEach(source -> {
                var other = listening.putIfAbsent(source, name);
                if (other != null) {
                    problems.add("Control " + name + " listens to the same message as " + other);
                }
            });
            checkOutputs(control, name, problems);
            checkRect(t, control, name, problems);
            checkFunction(t, control, name, problems);
        }
        checkDecorations(t, problems);
        return problems;
    }

    /** A button switches to normal or to a function a button makes; a control works in normal or such a function. */
    private static void checkFunction(MidiTemplate t, TemplateControl control, String name, List<String> problems) {
        var functions = t.functions();
        if (control.switchesTo() != null) {
            if (!control.kind().digital()) {
                problems.add("Control " + name + " switches the device, which only a button does");
            } else if (!TemplateControl.NORMAL.equals(control.switchesTo()) && !functions.contains(control.switchesTo())) {
                problems.add("Control " + name + " switches to '" + control.switchesTo() + "', which no button makes");
            }
        }
        if (control.worksIn() != null) {
            if (control.switchesTo() != null) {
                problems.add("Control " + name + " switches the device, so it works in every function");
            } else if (!TemplateControl.NORMAL.equals(control.worksIn()) && !functions.contains(control.worksIn())) {
                problems.add("Control " + name + " works in '" + control.worksIn() + "', which no button makes");
            }
        }
    }

    private static void checkDecorations(MidiTemplate t, List<String> problems) {
        if (t.layout() == null) {
            return;
        }
        var decorations = t.layout().decorations();
        if (decorations.size() > MAX_DECORATIONS) {
            problems.add("The layout has more than " + MAX_DECORATIONS + " decorations");
        }
        for (int i = 0; i < decorations.size(); i++) {
            var d = decorations.get(i);
            var name = "Decoration " + (i + 1);
            if (d.kind() == null) {
                problems.add(name + " has no kind");
                continue;
            }
            if (d.kind() == MidiTemplate.DecorationKind.text && (StringUtils.isBlank(d.text()) || d.text().length() > MAX_DECORATION_TEXT)) {
                problems.add(name + " needs text of at most " + MAX_DECORATION_TEXT + " characters");
            }
            if (d.size() != null && (d.size() <= 0 || d.size() > t.layout().height())) {
                problems.add(name + " has a text size outside the layout");
            }
            if (d.align() != null && !ALIGNS.contains(d.align())) {
                problems.add(name + " has align '" + d.align() + "', not start, center or end");
            }
            if (d.color() != null && !COLOR.matcher(d.color()).matches()) {
                problems.add(name + " has a color that is not #RRGGBB");
            }
            if (d.kind() == MidiTemplate.DecorationKind.image) {
                if (d.image() == null || d.image().length() > MAX_IMAGE_LENGTH || !IMAGE.matcher(d.image()).matches()) {
                    problems.add(name + " needs a picture embedded as PNG, JPEG, WebP or SVG of at most " + MAX_IMAGE_LENGTH / 1024 + " KB");
                }
            } else if (d.image() != null) {
                problems.add(name + " is not a picture but carries one");
            }
            var r = d.rect();
            if (r == null || r.w() <= 0 || r.h() <= 0) {
                problems.add(name + " has no size");
            } else if (r.x() < 0 || r.y() < 0 || r.x() + r.w() > t.layout().width() || r.y() + r.h() > t.layout().height()) {
                problems.add(name + " lies outside the layout");
            }
        }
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
        if (input == null && control.kind().digital()) { // a button that sends nothing, such as one the device acts on by itself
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
            if (output.recipe() == OutputRecipe.mackieMeter) {
                if (control.kind() != MidiTemplate.ControlKind.meter) {
                    problems.add("Control " + name + " has a mackieMeter output, which only a meter has");
                } else if (output.number() != null && output.number() > 7) {
                    problems.add("Control " + name + " has meter strip " + output.number() + ", not 0–7");
                }
            }
            if (output.recipe() == OutputRecipe.ccMeter && (control.kind() != MidiTemplate.ControlKind.meter || output.number() == null)) {
                problems.add("Control " + name + " has a ccMeter output, which only a meter has, with the number of its control change");
            }
            if (output.recipe() == OutputRecipe.sameAsInput && control.input() == null) {
                problems.add("Control " + name + " repeats its input but has none");
            }
            if (output.recipe() == OutputRecipe.sysex) {
                var pattern = output.pattern();
                if (pattern == null || pattern.length() > MAX_PATTERN_LENGTH || !SYSEX_PATTERN.matcher(pattern).matches()) {
                    problems.add("Control " + name + " has a SysEx pattern that is not hex bytes and {text:N}, {segments:N}, {dots:N} or {value7} slots");
                } else if (!wholeSysex(pattern)) {
                    problems.add("Control " + name + " has a SysEx pattern that must start with F0, end with F7 and hold bytes up to 7F between them");
                }
            }
            if (output.timeFormat() != null && !TIME_FORMAT.matcher(output.timeFormat()).matches()) {
                problems.add("Control " + name + " has a time format that is not HH, mm and ss with spaces, colons, points or dashes around them");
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
    private static void checkPush(TemplateControl control, String name, List<String> problems) {
        var push = control.push();
        if (push == null) {
            return;
        }
        if (control.kind() != ControlKind.knob && control.kind() != ControlKind.encoder && control.kind() != ControlKind.wheel) {
            problems.add("Control " + name + " is not a knob, so it has no push");
        } else if (push.type() != InputType.note && push.type() != InputType.ccButton) {
            problems.add("Control " + name + " has a push that is not a note or a button CC");
        }
    }

    /** The messages a control listens to: its input, and a knob's push. */
    private static List<String> sources(TemplateControl control) {
        if (control.kind().outputOnly()) {
            return List.of();
        }
        var out = new ArrayList<>(messages(control.input()));
        out.addAll(messages(control.push()));
        return out;
    }

    private static List<String> messages(@Nullable InputBinding input) {
        if (input == null || input.type() == null) {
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
