package com.getpcpanel.device.provider.midi.template;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.device.provider.midi.MidiProtocol;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;

/**
 * Translates between a template's MIDI messages and control values. Decoding turns an incoming message into the events
 * of the controls it belongs to: a value on the canonical 0–255 scale, or a button press or release. A relative control
 * (encoder, wheel) keeps a position that its ticks move and that {@link #seed} sets: an encoder's stops at 0 and 255, a wheel's wraps around
 * unless it was seeded (it shows a level). Encoding turns a
 * level, a light state or a text into the messages the control's outputs describe.
 *
 * <p>Not thread-safe: decoding and {@link #seed} share the relative controls' positions, so the owner calls both under one lock.
 * Encoding is stateless.
 */
public final class MidiTemplateCodec {
    private static final int MAX_14 = 16383;
    private static final int DEFAULT_STEP = 4;
    private static final int SCRIBBLE_WIDTH = 7;
    private static final int SCRIBBLE_LINE_OFFSET = 0x38;
    private static final int TIMECODE_FIRST_CC = 0x40;
    private static final int TIMECODE_WIDTH = 10;
    private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?");
    /** The seconds of a time format, with what stands before them. */
    private static final Pattern SECONDS = Pattern.compile("[ .:-]*ss");
    /** A colon among a segment display's digits, beside the bits of the segments (0–6) and the decimal point (7). */
    private static final int COLON = 0x100;
    private static final int MACKIE_RING_FILL = 0x20;
    /** A Mackie meter's top level; above it are the codes that set ({@code 0xE}) and clear ({@code 0xF}) its clip light. */
    private static final int MACKIE_METER_TOP = 12;
    private static final int DEFAULT_METER_SEGMENTS = 8;
    private static final int MACKIE_CLIP_ON = 0xE;
    private static final int MACKIE_CLIP_OFF = 0xF;
    private static final Pattern SLOT = Pattern.compile("\\{(text|segments|dots):(\\d+)}|\\{value7}|([0-9A-Fa-f]{2})");
    /** The segments (bit 0 is a, bit 6 is g) of the characters from space to underscore; a character without a look of its own is blank. */
    private static final int[] SEGMENTS = {
            0x00, 0x06, 0x22, 0x00, 0x6D, 0x00, 0x00, 0x20, 0x39, 0x0F, 0x00, 0x00, 0x00, 0x40, 0x00, 0x52, // space ! " $ ' ( ) - /
            0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F, // 0-9
            0x00, 0x00, 0x00, 0x48, 0x00, 0x53, 0x00, // = ?
            0x77, 0x7C, 0x39, 0x5E, 0x79, 0x71, 0x3D, 0x76, 0x06, 0x1E, 0x75, 0x38, 0x37, // A-M
            0x54, 0x5C, 0x73, 0x67, 0x50, 0x6D, 0x78, 0x3E, 0x1C, 0x7E, 0x76, 0x6E, 0x5B, // N-Z
            0x39, 0x64, 0x0F, 0x23, 0x08 }; // [ \\ ] ^ _

    private final List<TemplateControl> inputs;
    private final Map<String, TemplateControl> byId = new HashMap<>();
    private final Map<String, Integer> positions = new HashMap<>();
    /** Relative controls seeded from a level they show; a wheel among them stops at its ends. */
    private final Set<String> levelled = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> fourteenBit = new HashMap<>();
    private final Map<String, Boolean> ccButtonState = new HashMap<>();
    /** The meters whose clip light is lit. */
    private final Set<String> clipping = ConcurrentHashMap.newKeySet();

    public MidiTemplateCodec(MidiTemplate template) {
        inputs = template.controls().stream().filter(c -> c.input() != null || c.push() != null).toList();
        template.controls().forEach(c -> byId.put(c.id(), c));
    }

    public sealed interface ControlEvent permits Analog, Button {
        String controlId();
    }

    /**
     * A control's value on the 0–255 scale. A control that sends steps (a jog wheel, a relative encoder) also gives the
     * steps it turned ({@code ticks}, negative downwards); its value is then the position those steps moved it to.
     */
    public record Analog(String controlId, int value, @Nullable Integer ticks) implements ControlEvent {
        public Analog(String controlId, int value) {
            this(controlId, value, null);
        }
    }

    public record Button(String controlId, boolean pressed) implements ControlEvent {
    }

    public enum LightState {
        off, on, blink
    }

    // ── decoding ──────────────────────────────────────────────────────────

    public List<ControlEvent> decode(MidiMessage message) {
        var command = message.status() & 0xF0;
        var channel = message.status() & 0x0F;
        var result = new ArrayList<ControlEvent>(1);
        for (var control : inputs) {
            var input = control.input();
            if (input != null && input.channel() == channel) {
                decodeFor(control, input, command, message.data1() & 0x7F, message.data2() & 0x7F, result);
            }
            var push = control.push();
            if (push != null && push.channel() == channel) { // a knob's press, reported as the knob's button
                decodeFor(control, push, command, message.data1() & 0x7F, message.data2() & 0x7F, result);
            }
        }
        return result;
    }

    private void decodeFor(TemplateControl control, InputBinding input, int command, int d1, int d2, List<ControlEvent> out) {
        var id = control.id();
        switch (input.type()) {
            case pitchBend -> {
                if (command == 0xE0) {
                    out.add(new Analog(id, scale14(d1 | d2 << 7)));
                }
            }
            case cc -> {
                if (command == 0xB0 && d1 == input.number()) {
                    out.add(input.encoding() == null ? new Analog(id, MidiProtocol.normalize7bit(d2)) : relative(control, input, d2));
                }
            }
            case cc14 -> {
                if (command == 0xB0 && (d1 == input.number() || d1 == input.number() + 32)) {
                    var current = fourteenBit.getOrDefault(id, 0);
                    var combined = d1 == input.number() ? (d2 << 7) | (current & 0x7F) : (current & ~0x7F) | d2;
                    fourteenBit.put(id, combined);
                    out.add(new Analog(id, scale14(combined)));
                }
            }
            case note -> {
                if ((command == 0x90 || command == 0x80) && d1 == input.number()) {
                    out.add(new Button(id, command == 0x90 && d2 > 0));
                }
            }
            case ccButton -> {
                if (command == 0xB0 && d1 == input.number()) {
                    var pressed = d2 >= 64;
                    if (pressed != Boolean.TRUE.equals(ccButtonState.put(id, pressed))) { // a first "off" is no release
                        out.add(new Button(id, pressed));
                    }
                }
            }
            case programChange -> {
                if (command == 0xC0 && d1 == input.number()) {
                    out.add(new Button(id, true));
                    out.add(new Button(id, false));
                }
            }
        }
    }

    private Analog relative(TemplateControl control, InputBinding input, int value) {
        var sent = switch (input.encoding()) {
            case signMagnitude -> (value & 0x40) != 0 ? -(value & 0x3F) : value & 0x3F;
            case twosComplement -> value >= 64 ? value - 128 : value;
            case binaryOffset -> value - 64;
        };
        return turn(control, Boolean.TRUE.equals(input.reversed()) ? -sent : sent);
    }

    /** Turns a relative control {@code ticks} steps (negative downwards) from where it stands. */
    public Analog turn(TemplateControl control, int ticks) {
        var input = control.input();
        var step = input == null || input.step() == null ? DEFAULT_STEP : input.step();
        var moved = positions.getOrDefault(control.id(), 0) + Math.clamp((long) ticks * step, -MAX_MOVE, MAX_MOVE);
        // a wheel turns endlessly (a jog wheel), unless it shows a level (a volume): then, like an encoder, it stops at its ends
        var endless = control.kind() == ControlKind.wheel && !levelled.contains(control.id());
        var position = endless ? (int) Math.floorMod(moved, 256L) : (int) Math.clamp(moved, 0, 255);
        positions.put(control.id(), position);
        return new Analog(control.id(), position, ticks);
    }

    /**
     * The most one reading moves a relative control: under a quarter turn of the 0–255 range, so a wheel's wrap (a jump
     * of more than three quarters, as Step actions reads it) is never mistaken for a fast turn.
     */
    public static final int MAX_MOVE = 63;

    /** Sets where a relative control's ticks move from, e.g. the level of what it controls. */
    public void seed(String controlId, int value) {
        levelled.add(controlId);
        positions.put(controlId, Math.clamp(value, 0, 255));
    }

    /** Off at 0, else 1–11, so any level above 0 lights at least one segment. */
    private static int ringPosition(int value) {
        return value == 0 ? 0 : Math.max(1, Math.round(value * 11f / 255));
    }

    /** Rounded, so a position the device reported comes back as the value it sent. */
    private static int scale7(int value) {
        return Math.round(value * 127f / 255);
    }

    private static int scale14(int value) {
        return value * 255 / MAX_14;
    }

    // ── encoding ──────────────────────────────────────────────────────────

    static final int MACKIE_STRIPS = 8;
    /** The SELECT button and light of the first Mackie channel strip; the next strips follow it. */
    private static final int MACKIE_SELECT = 24;

    /** Whether the message is a press of a Mackie strip's SELECT, which a single-strip device also sends when it moves on. */
    public static boolean selectsMackieStrip(MidiMessage message) {
        return message.status() == 0x90 && message.data2() > 0
                && message.data1() >= MACKIE_SELECT && message.data1() < MACKIE_SELECT + MACKIE_STRIPS;
    }

    /** The messages that leave only Mackie strip {@code strip} selected; none for null. */
    public static List<byte[]> encodeMackieStrip(@Nullable Integer strip) {
        var out = new ArrayList<byte[]>();
        for (var i = 0; strip != null && i < MACKIE_STRIPS; i++) {
            if (i != strip) {
                out.add(shortMessage(0x90, 0, MACKIE_SELECT + i, 0));
            }
        }
        if (strip != null) {
            out.add(shortMessage(0x90, 0, MACKIE_SELECT + strip, 127));
        }
        return out;
    }

    /** The messages that show {@code value} (0–255) on the control: a motor fader, an LED ring, a value in a SysEx. */
    public List<byte[]> encodeLevel(String controlId, int value) {
        var control = byId.get(controlId);
        var out = new ArrayList<byte[]>();
        if (control == null) {
            return out;
        }
        var v = Math.clamp(value, 0, 255);
        for (var output : control.outputs()) {
            switch (output.recipe()) {
                case sameAsInput -> sameAsInput(control.input(), v, out);
                case ccValue -> {
                    if (output.on() == null) {
                        out.add(shortMessage(0xB0, channel(output, control), number(output, control), scale7(v)));
                    }
                }
                case mackieRing -> out.add(shortMessage(0xB0, channel(output, control), number(output, control), MACKIE_RING_FILL | ringPosition(v)));
                case sysex -> out.add(sysex(output, List.of(), v));
                default -> {
                }
            }
        }
        return out;
    }

    /**
     * For a meter that lights one LED at a time: a message for each LED that {@code value} (0–255) lights, from the first,
     * or the one that turns it dark. Empty for any other meter.
     */
    public List<byte[]> encodeMeterLeds(String controlId, int value) {
        var control = byId.get(controlId);
        var output = control == null ? null : control.outputs().stream().filter(o -> o.recipe() == OutputRecipe.ccMeter).findFirst().orElse(null);
        if (output == null) {
            return List.of();
        }
        var count = control.segments() == null ? DEFAULT_METER_SEGMENTS : control.segments();
        var lit = Math.round(Math.clamp(value, 0, 255) * count / 255f);
        return IntStream.rangeClosed(Math.min(1, lit), lit)
                        .mapToObj(led -> shortMessage(0xB0, channel(output, control), number(output, control), Math.min(127, led * 128 / count)))
                        .toList();
    }

    /**
     * The messages that show {@code value} (0–255) on a meter, except on one {@link #encodeMeterLeds} fills. A Mackie meter's clip light comes on at full scale and goes
     * off once the level falls.
     */
    public List<byte[]> encodeMeter(String controlId, int value) {
        var control = byId.get(controlId);
        var out = new ArrayList<byte[]>();
        if (control == null) {
            return out;
        }
        var v = Math.clamp(value, 0, 255);
        for (var output : control.outputs()) {
            switch (output.recipe()) {
                case mackieMeter -> {
                    var strip = (output.number() == null ? 0 : output.number()) << 4;
                    var channel = output.channel() == null ? 0 : output.channel();
                    var clip = v == 255;
                    if (!clip && clipping.remove(controlId)) {
                        out.add(channelPressure(channel, strip | MACKIE_CLIP_OFF));
                    }
                    out.add(channelPressure(channel, strip | (v * MACKIE_METER_TOP + 127) / 255));
                    if (clip && clipping.add(controlId)) {
                        out.add(channelPressure(channel, strip | MACKIE_CLIP_ON));
                    }
                }
                case ccValue -> out.add(shortMessage(0xB0, channel(output, control), number(output, control), scale7(v)));
                case sysex -> out.add(sysex(output, List.of(), v));
                default -> {
                }
            }
        }
        return out;
    }

    private static byte[] channelPressure(int channel, int value) {
        return new byte[] { (byte) (0xD0 | (channel & 0x0F)), (byte) (value & 0x7F) };
    }

    /** The messages that light, dim or blink the control's light. */
    public List<byte[]> encodeLight(String controlId, LightState state) {
        var control = byId.get(controlId);
        var out = new ArrayList<byte[]>();
        if (control == null) {
            return out;
        }
        for (var output : control.outputs()) {
            if (output.recipe() == OutputRecipe.noteLed) {
                out.add(shortMessage(0x90, channel(output, control), number(output, control), lightValue(output, state, 127, 0, 1)));
            } else if (output.recipe() == OutputRecipe.ccValue && output.on() != null) {
                out.add(shortMessage(0xB0, channel(output, control), number(output, control), lightValue(output, state, 127, 0, 127)));
            }
        }
        return out;
    }

    /**
     * The messages that show {@code text} on the control's display: its n-th line on the control's n-th text output. A SysEx
     * output takes a line for each of its text slots.
     */
    public List<byte[]> encodeText(String controlId, String text) {
        var control = byId.get(controlId);
        var out = new ArrayList<byte[]>();
        if (control == null) {
            return out;
        }
        var lines = text.split("\n", -1);
        var line = 0;
        for (var output : control.outputs()) {
            var shown = line < lines.length ? lines[line] : "";
            switch (output.recipe()) {
                case mackieScribble -> out.add(scribble(output, shown));
                case mackieTimecode -> out.addAll(timecode(output, shown));
                case sysex -> {
                    var taken = Math.max(1, textSlots(output).size());
                    out.add(sysex(output, lines.length <= line ? List.of() : List.of(lines).subList(line, Math.min(lines.length, line + taken)), 0));
                    line += taken - 1;
                }
                default -> {
                    continue;
                }
            }
            line++;
        }
        return out;
    }

    /** What the control's display shows for {@code text}, as {@link #encodeText} sends it: cut to its width, a 7-segment display's text at the right. */
    public ShownText shownText(String controlId, String text) {
        var control = byId.get(controlId);
        var lines = new ArrayList<String>();
        var digits = new ArrayList<Integer>();
        if (control != null) {
            var given = new ArrayDeque<>(List.of(text.split("\n", -1)));
            for (var output : control.outputs()) {
                switch (output.recipe()) {
                    case mackieScribble -> lines.add(shownLine(given.poll(), output.width() == null ? SCRIBBLE_WIDTH : output.width()));
                    case mackieTimecode -> digits.addAll(shownDigits(asShown(output, given.poll(), true), output.width() == null ? TIMECODE_WIDTH : output.width(), COLON));
                    case sysex -> {
                        for (var slot : textSlots(output)) {
                            if ("segments".equals(slot.name())) {
                                digits.addAll(shownDigits(asShown(output, given.poll(), true), slot.size(), 0));
                            } else {
                                lines.add(shownLine(asShown(output, given.poll(), false), slot.size()));
                            }
                        }
                    }
                    default -> {
                    }
                }
            }
        }
        return new ShownText(lines, digits);
    }

    private static String shownLine(@Nullable String text, int width) {
        return new String(ascii(text, width), StandardCharsets.US_ASCII);
    }

    /** The digits of {@code text}; {@code colon} is what one with a colon shows, 0 on a display that is sent segments, of which a colon has none. */
    private static List<Integer> shownDigits(String text, int width, int colon) {
        var dots = new ArrayList<Boolean>();
        var segments = segments(text, width, dots);
        var characters = StringUtils.leftPad(new String(ascii(text, text.length()), StandardCharsets.US_ASCII).replaceAll("(?<=[^.])\\.", ""), width);
        var first = characters.length() - width;
        return IntStream.range(0, width).mapToObj(i -> segments[i] | (dots.get(i) ? 0x80 : 0) | (characters.charAt(first + i) == ':' ? colon : 0)).toList();
    }

    /** The characters a control's text output holds: a 7-segment group's digits, else 0 (a display's own width). */
    public static int textWidth(MidiTemplate.TemplateControl control) {
        return control.outputs().stream().flatMapToInt(o -> switch (o.recipe()) {
            case mackieTimecode -> IntStream.of(o.width() == null ? TIMECODE_WIDTH : o.width());
            case sysex -> textSlots(o).stream().filter(slot -> "segments".equals(slot.name())).mapToInt(Slot::size);
            default -> IntStream.empty();
        }).max().orElse(0);
    }

    /** The characters a line of a control's text holds; 0 when its outputs don't tell. */
    public static int textColumns(MidiTemplate.TemplateControl control) {
        return control.outputs().stream().flatMapToInt(o -> switch (o.recipe()) {
            case mackieScribble -> IntStream.of(o.width() == null ? SCRIBBLE_WIDTH : o.width());
            case sysex -> textSlots(o).stream().mapToInt(Slot::size);
            default -> IntStream.empty();
        }).min().orElseGet(() -> textWidth(control));
    }

    /** A place for a line of text in a SysEx pattern. */
    private record Slot(String name, int size) {
    }

    private static List<Slot> textSlots(OutputBinding output) {
        return output.pattern() == null ? List.of()
                : SLOT.matcher(output.pattern()).results()
                      .filter(m -> m.group(1) != null && !"dots".equals(m.group(1)))
                      .map(m -> new Slot(m.group(1), Integer.parseInt(m.group(2)))).toList();
    }

    /** The lines of text a display shows, each on its own output; null for a control that shows no text. */
    public static @Nullable Integer textLines(MidiTemplate.TemplateControl control) {
        if (control.kind() != MidiTemplate.ControlKind.display && control.kind() != MidiTemplate.ControlKind.segmentDisplay) {
            return null;
        }
        var lines = control.outputs().stream().mapToInt(o -> switch (o.recipe()) {
            case mackieScribble, mackieTimecode -> 1;
            case sysex -> Math.max(1, textSlots(o).size());
            default -> 0;
        }).sum();
        return lines == 0 ? null : lines;
    }

    /** Whether the control shows a position: a motor, an LED ring, a value in a SysEx. */
    public static boolean showsLevel(MidiTemplate.TemplateControl control) {
        return control.kind() != MidiTemplate.ControlKind.meter && control.outputs().stream().anyMatch(o -> switch (o.recipe()) {
            case sameAsInput -> !control.kind().digital();
            case ccValue -> o.on() == null && !control.kind().digital();
            case mackieRing -> true;
            case sysex -> !control.kind().digital() && control.kind() != MidiTemplate.ControlKind.display && control.kind() != MidiTemplate.ControlKind.segmentDisplay;
            default -> false;
        });
    }

    /** Whether the control has a light. */
    public static boolean showsLight(MidiTemplate.TemplateControl control) {
        return control.outputs().stream().anyMatch(o -> o.recipe() == OutputRecipe.noteLed
                || (o.recipe() == OutputRecipe.ccValue && o.on() != null));
    }

    /** Whether the control is a meter of which the device lights one LED at a time. */
    public static boolean lightsOneLedAtATime(MidiTemplate.TemplateControl control) {
        return control.kind() == MidiTemplate.ControlKind.meter && control.outputs().stream().anyMatch(o -> o.recipe() == OutputRecipe.ccMeter);
    }

    /** Whether the control is a meter with an output. */
    public static boolean showsMeter(MidiTemplate.TemplateControl control) {
        return control.kind() == MidiTemplate.ControlKind.meter && control.outputs().stream()
                .anyMatch(o -> o.recipe() == OutputRecipe.mackieMeter || o.recipe() == OutputRecipe.ccMeter || o.recipe() == OutputRecipe.ccValue || o.recipe() == OutputRecipe.sysex);
    }

    /** Whether the control shows text. */
    public static boolean showsText(MidiTemplate.TemplateControl control) {
        return control.kind() == MidiTemplate.ControlKind.display || control.kind() == MidiTemplate.ControlKind.segmentDisplay;
    }

    private static void sameAsInput(InputBinding input, int v, List<byte[]> out) {
        if (input == null) {
            return;
        }
        var value14 = v * MAX_14 / 255;
        switch (input.type()) {
            case pitchBend -> out.add(shortMessage(0xE0, input.channel(), value14 & 0x7F, value14 >> 7));
            case cc -> out.add(shortMessage(0xB0, input.channel(), input.number(), scale7(v)));
            case cc14 -> {
                out.add(shortMessage(0xB0, input.channel(), input.number(), value14 >> 7));
                out.add(shortMessage(0xB0, input.channel(), input.number() + 32, value14 & 0x7F));
            }
            case note, ccButton -> out.add(shortMessage(input.type() == InputType.note ? 0x90 : 0xB0, input.channel(), input.number(), v >= 128 ? 127 : 0));
            case programChange -> {
            }
        }
    }

    private static int lightValue(OutputBinding output, LightState state, int on, int off, int blink) {
        return switch (state) {
            case on -> output.on() == null ? on : output.on();
            case off -> output.off() == null ? off : output.off();
            case blink -> output.blink() == null ? blink : output.blink();
        };
    }

    private static int channel(OutputBinding output, TemplateControl control) {
        if (output.channel() != null) {
            return output.channel();
        }
        return control.input() == null ? 0 : control.input().channel();
    }

    private static int number(OutputBinding output, TemplateControl control) {
        if (output.number() != null) {
            return output.number();
        }
        return control.input() == null ? 0 : control.input().number();
    }

    private static byte[] shortMessage(int command, int channel, int d1, int d2) {
        return new byte[] { (byte) (command | (channel & 0x0F)), (byte) (d1 & 0x7F), (byte) (d2 & 0x7F) };
    }

    private static byte[] scribble(OutputBinding output, String text) {
        var width = output.width() == null ? SCRIBBLE_WIDTH : output.width();
        var offset = (output.offset() == null ? 0 : output.offset()) + (output.line() == null ? 0 : output.line()) * SCRIBBLE_LINE_OFFSET;
        var deviceId = output.deviceId() == null ? 0x14 : output.deviceId();
        var bytes = new ByteArrayOutputStream();
        bytes.writeBytes(new byte[] { (byte) 0xF0, 0x00, 0x00, 0x66, (byte) deviceId, 0x12, (byte) (offset & 0x7F) });
        bytes.writeBytes(ascii(text, width));
        bytes.write(0xF7);
        return bytes.toByteArray();
    }

    /**
     * {@code text} for one line of an output, with a time in it written as its {@link OutputBinding#timeFormat} has it. On
     * 7-segment digits, spaces around that format give the time a place: it always stands there, and what is before and
     * after it goes on from there to the left and right, cut where the digits end. Digits get no colon unless the format has
     * one, as most have none.
     */
    private static String asShown(OutputBinding output, @Nullable String text, boolean digits) {
        var line = text == null ? "" : text;
        var format = output.timeFormat() == null ? "" : output.timeFormat();
        var colons = !digits || format.contains(":");
        var time = TIME.matcher(line);
        if (format.isEmpty() || !time.find()) {
            return colons ? line : line.replace(":", "");
        }
        var written = format.strip();
        if (time.group(3) == null) {
            written = SECONDS.matcher(written).replaceFirst("");
        }
        written = written.replace("HH", digits ? StringUtils.leftPad(time.group(1), 2) : time.group(1)).replace("mm", time.group(2))
                         .replace("ss", Objects.toString(time.group(3), ""));
        var before = line.substring(0, time.start());
        var after = line.substring(time.end());
        if (!colons) {
            before = before.replace(":", "");
            after = after.replace(":", "");
        }
        var placed = digits && !format.equals(format.strip());
        return before + (placed ? onDigits(written + after, digitCount(format.stripLeading())) : written + after);
    }

    /** {@code text} cut or filled up to {@code count} digits; a point goes with the digit before it. */
    private static String onDigits(String text, int count) {
        var end = text.length();
        while (digitCount(text.substring(0, end)) > count) {
            end--;
        }
        return text.substring(0, end) + " ".repeat(count - digitCount(text.substring(0, end)));
    }

    private static int digitCount(String text) {
        return (int) text.chars().filter(c -> c != '.').count();
    }

    private static List<byte[]> timecode(OutputBinding output, String text) {
        var width = output.width() == null ? TIMECODE_WIDTH : output.width();
        var digits = new ArrayList<Integer>();
        var shown = asShown(output, text, true);
        var ascii = ascii(shown, shown.length());
        for (var b : ascii) {
            if (b == '.' && !digits.isEmpty()) {
                digits.set(digits.size() - 1, digits.getLast() | 0x40);
            } else {
                digits.add(segment(b));
            }
        }
        var out = new ArrayList<byte[]>(width);
        for (var i = 0; i < width; i++) {
            var fromRight = digits.size() - 1 - i;
            var code = fromRight >= 0 ? digits.get(fromRight) : segment(' ');
            var first = output.number() == null ? TIMECODE_FIRST_CC : output.number(); // another digit group starts elsewhere
            out.add(shortMessage(0xB0, output.channel() == null ? 0 : output.channel(), first + i, code));
        }
        return out;
    }

    /** Mackie's 7-segment character code: letters 0x40–0x5F as c − 0x40, digits and symbols 0x20–0x3F as c. */
    private static int segment(int c) {
        var upper = Character.toUpperCase(c);
        if (upper >= 0x40 && upper <= 0x5F) {
            return upper - 0x40;
        }
        return upper >= 0x20 && upper <= 0x3F ? upper : 0x20;
    }

    /**
     * The pattern's message: each {@code {text:N}} and {@code {segments:N}} shows the next line. {@code segments} is a byte of
     * segments per digit, and {@code {dots:N}} a byte with the decimal points of the next N of all those digits.
     */
    private static byte[] sysex(OutputBinding output, List<String> lines, int value) {
        var bytes = new ByteArrayOutputStream();
        var slots = SLOT.matcher(output.pattern()).results().toList();
        var dots = new ArrayList<Boolean>();
        var shown = new ArrayDeque<>(lines);
        var texts = new ArrayDeque<byte[]>();
        for (var slot : slots) { // the texts first: a pattern may have its dots before its digits
            if ("text".equals(slot.group(1))) {
                texts.add(ascii(asShown(output, shown.poll(), false), Integer.parseInt(slot.group(2))));
            } else if ("segments".equals(slot.group(1))) {
                texts.add(segments(asShown(output, shown.poll(), true), Integer.parseInt(slot.group(2)), dots));
            }
        }
        var digit = 0;
        for (var slot : slots) {
            if ("dots".equals(slot.group(1))) {
                var bits = 0;
                for (var i = 0; i < Integer.parseInt(slot.group(2)); i++, digit++) {
                    bits |= digit < dots.size() && dots.get(digit) ? 1 << i : 0;
                }
                bytes.write(bits);
            } else if (slot.group(1) != null) {
                bytes.writeBytes(texts.remove());
            } else if (slot.group(3) != null) {
                bytes.write(Integer.parseInt(slot.group(3), 16));
            } else {
                bytes.write(scale7(value));
            }
        }
        return bytes.toByteArray();
    }

    /** {@code text} at the right of {@code width} digits, a byte of segments each; a point goes with the digit before it, in {@code dots}. */
    private static byte[] segments(String text, int width, List<Boolean> dots) {
        var digits = new ArrayList<Integer>();
        var points = new ArrayList<Boolean>();
        for (var c : ascii(text, text.length())) {
            if (c == '.' && !points.isEmpty() && !points.getLast()) {
                points.set(points.size() - 1, true);
            } else {
                var upper = Character.toUpperCase(c);
                digits.add(upper <= '_' ? SEGMENTS[upper - ' '] : 0);
                points.add(c == '.');
            }
        }
        var out = new byte[width];
        for (var i = 0; i < width; i++) {
            var from = digits.size() - width + i;
            out[i] = (byte) (from < 0 ? 0 : digits.get(from));
            dots.add(from >= 0 && points.get(from));
        }
        return out;
    }

    /**
     * {@code text} as printable ASCII: accents removed, dashes, quotes and an ellipsis as their ASCII look, anything else
     * as {@code ?}, padded or cut to {@code width}.
     */
    static byte[] ascii(String text, int width) {
        var punctuated = (text == null ? "" : text).replaceAll("[\\u2012-\\u2015\\u2212]", "-").replaceAll("[\\u2018\\u2019\\u201A\\u2032]", "'")
                                                   .replaceAll("[\\u201C\\u201D\\u201E\\u2033]", "\"").replace("\u2026", "...");
        var plain = Normalizer.normalize(punctuated, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        var out = new byte[width];
        for (var i = 0; i < width; i++) {
            var c = i < plain.length() ? plain.charAt(i) : ' ';
            out[i] = (byte) (c >= 0x20 && c < 0x7F ? c : '?');
        }
        return out;
    }
}
