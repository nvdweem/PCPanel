package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.Analog;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.Button;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.ControlEvent;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;

class MidiTemplateCodecTest {
    private static final String TEMPLATE = """
            {
              "formatVersion": 1, "id": "codec", "name": "Codec",
              "layout": { "width": 100, "height": 100 },
              "controls": [
                { "id": "fader", "kind": "fader", "input": { "type": "pitchBend", "channel": 0, "number": 0 },
                  "outputs": [ { "recipe": "sameAsInput" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "knob", "kind": "knob", "input": { "type": "cc", "channel": 0, "number": 7 },
                  "outputs": [ { "recipe": "sameAsInput" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "fine", "kind": "knob", "input": { "type": "cc14", "channel": 0, "number": 1 },
                  "outputs": [ { "recipe": "sameAsInput" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "play", "kind": "button", "input": { "type": "note", "channel": 0, "number": 94 },
                  "outputs": [ { "recipe": "noteLed" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "touch", "kind": "touch", "input": { "type": "note", "channel": 0, "number": 104 },
                  "outputs": [], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "toggle", "kind": "button", "input": { "type": "ccButton", "channel": 0, "number": 20 },
                  "outputs": [ { "recipe": "ccValue", "on": 127, "off": 0 } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "program", "kind": "pad", "input": { "type": "programChange", "channel": 0, "number": 5 },
                  "outputs": [], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "jog", "kind": "wheel", "input": { "type": "cc", "channel": 0, "number": 60, "encoding": "signMagnitude" },
                  "outputs": [], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "twos", "kind": "encoder", "input": { "type": "cc", "channel": 0, "number": 61, "encoding": "twosComplement" },
                  "outputs": [], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "offset", "kind": "encoder", "input": { "type": "cc", "channel": 0, "number": 62, "encoding": "binaryOffset", "step": 2 },
                  "outputs": [ { "recipe": "ccValue", "channel": 0, "number": 48 } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "pan", "kind": "encoder", "input": { "type": "cc", "channel": 0, "number": 16, "encoding": "signMagnitude" },
                  "outputs": [ { "recipe": "mackieRing", "number": 48 } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "strip", "kind": "display",
                  "outputs": [ { "recipe": "mackieScribble", "line": 1 } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "time", "kind": "segmentDisplay",
                  "outputs": [ { "recipe": "mackieTimecode", "width": 10 } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "meter", "kind": "meter", "follows": "fader", "segments": 8,
                  "outputs": [ { "recipe": "mackieMeter", "number": 1 } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "ccMeter", "kind": "meter",
                  "outputs": [ { "recipe": "ccValue", "number": 90 } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "custom", "kind": "display",
                  "outputs": [ { "recipe": "sysex", "pattern": "F0 7D 01 {value7} {text:3} F7" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "twoLines", "kind": "display",
                  "outputs": [ { "recipe": "sysex", "pattern": "F0 7D {text:3} {text:2} F7" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "digits", "kind": "segmentDisplay",
                  "outputs": [ { "recipe": "sysex", "pattern": "F0 7D {segments:9} {dots:7} {dots:2} F7" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } }
              ]
            }
            """;

    private MidiTemplateCodec codec;

    @BeforeEach
    void setUp() {
        codec = new MidiTemplateCodec(MidiTemplate.read(TEMPLATE));
    }

    /** The events of a message, by control and value: {@link #stepsAreGivenWithThePosition} covers the steps. */
    private List<ControlEvent> decode(int status, int d1, int d2) {
        return codec.decode(new MidiMessage(status, d1, d2)).stream()
                .map(e -> e instanceof Analog a ? (ControlEvent) new Analog(a.controlId(), a.value()) : e)
                .toList();
    }

    private static byte[] bytes(int... values) {
        var data = new byte[values.length];
        for (var i = 0; i < values.length; i++) {
            data[i] = (byte) values[i];
        }
        return data;
    }

    // ── decoding ──────────────────────────────────────────────────────────

    @Test
    void aKnobOfWhichOnlyThePressIsKnownIsPressed() {
        var codec = new MidiTemplateCodec(MidiTemplate.read("""
                {"formatVersion": 1, "id": "t", "name": "T", "layout": {"width": 10, "height": 10}, "controls": [
                  {"id": "k", "kind": "knob", "push": {"type": "note", "channel": 0, "number": 5}, "outputs": [], "rect": {"x": 0, "y": 0, "w": 1, "h": 1}}]}"""));

        assertEquals(List.of(new MidiTemplateCodec.Button("k", true)), codec.decode(new MidiMessage(0x90, 5, 127)));
    }

    @Test
    void punctuationADisplayLacksBecomesItsAsciiLook() {
        assertEquals("- -'\"..", new String(MidiTemplateCodec.ascii("\u2014 \u2013\u2019\u201C\u2026", 7), java.nio.charset.StandardCharsets.US_ASCII).trim());
    }

    @Test
    void ccScalesTo255() {
        assertEquals(List.of(new Analog("knob", 255)), decode(0xB0, 7, 127));
        assertEquals(List.of(new Analog("knob", 0)), decode(0xB0, 7, 0));
    }

    @Test
    void pitchBendIsFourteenBit() {
        assertEquals(List.of(new Analog("fader", 255)), decode(0xE0, 0x7F, 0x7F));
        assertEquals(List.of(new Analog("fader", 127)), decode(0xE0, 0x00, 0x40));
    }

    @Test
    void cc14CombinesHalves() {
        decode(0xB0, 1, 0x7F);
        assertEquals(List.of(new Analog("fine", 255)), decode(0xB0, 33, 0x7F));
    }

    @Test
    void cc14WithoutLsbStillMoves() {
        assertEquals(List.of(new Analog("fine", 127)), decode(0xB0, 1, 0x40));
        assertEquals(List.of(new Analog("fine", 253)), decode(0xB0, 1, 0x7F));
    }

    @Test
    void noteAndTouchAreButtons() {
        assertEquals(List.of(new Button("play", true)), decode(0x90, 94, 127));
        assertEquals(List.of(new Button("play", false)), decode(0x90, 94, 0));
        assertEquals(List.of(new Button("play", false)), decode(0x80, 94, 64));
        assertEquals(List.of(new Button("touch", true)), decode(0x90, 104, 127));
    }

    @Test
    void ccButtonEmitsOnChangeOnly() {
        assertEquals(List.of(new Button("toggle", true)), decode(0xB0, 20, 127));
        assertTrue(decode(0xB0, 20, 100).isEmpty());
        assertEquals(List.of(new Button("toggle", false)), decode(0xB0, 20, 0));
    }

    @Test
    void programChangePressesAndReleases() {
        assertEquals(List.of(new Button("program", true), new Button("program", false)), decode(0xC0, 5, 0));
    }

    @Test
    void stepsAreGivenWithThePosition() {
        codec.seed("jog", 100);
        assertEquals(List.of(new Analog("jog", 104, 1)), codec.decode(new MidiMessage(0xB0, 60, 1)));
        assertEquals(List.of(new Analog("jog", 92, -3)), codec.decode(new MidiMessage(0xB0, 60, 67)));
        assertEquals(List.of(new Analog("knob", 255, null)), codec.decode(new MidiMessage(0xB0, 7, 127)), "a control with a position sends no steps");
    }

    @Test
    void signMagnitudeSteps() {
        codec.seed("jog", 100);
        assertEquals(List.of(new Analog("jog", 104)), decode(0xB0, 60, 1));
        assertEquals(List.of(new Analog("jog", 92)), decode(0xB0, 60, 67));
    }

    @Test
    void twosComplementSteps() {
        codec.seed("twos", 100);
        assertEquals(List.of(new Analog("twos", 96)), decode(0xB0, 61, 127));
        assertEquals(List.of(new Analog("twos", 100)), decode(0xB0, 61, 1));
    }

    @Test
    void binaryOffsetSteps() {
        codec.seed("offset", 100);
        assertEquals(List.of(new Analog("offset", 102)), decode(0xB0, 62, 65));
        assertEquals(List.of(new Analog("offset", 98)), decode(0xB0, 62, 62));
    }

    @Test
    void aReversedControlTurnsTheOtherWayInEveryEncoding() {
        assertEquals(List.of(1, -1), reversedTicks("signMagnitude", 65, 1));
        assertEquals(List.of(1, -1), reversedTicks("twosComplement", 127, 1));
        assertEquals(List.of(1, -1), reversedTicks("binaryOffset", 63, 65));
    }

    private static List<Integer> reversedTicks(String encoding, int... values) {
        var reversed = new MidiTemplateCodec(MidiTemplate.read("""
                {"formatVersion": 1, "id": "t", "name": "T", "layout": {"width": 10, "height": 10}, "controls": [
                 {"id": "jog", "kind": "wheel", "input": {"type": "cc", "channel": 0, "number": 88, "encoding": "%s", "reversed": true}, "outputs": [],
                  "rect": {"x": 0, "y": 0, "w": 1, "h": 1}}]}""".formatted(encoding)));
        return java.util.Arrays.stream(values).boxed()
                               .flatMap(value -> reversed.decode(new MidiMessage(0xB0, 88, value)).stream())
                               .map(event -> ((Analog) event).ticks()).toList();
    }

    @Test
    void anOnOffControlsFirstReleaseIsNoRelease() {
        var onOff = new MidiTemplateCodec(MidiTemplate.read("""
                {"formatVersion": 1, "id": "t", "name": "T", "layout": {"width": 10, "height": 10}, "controls": [
                 {"id": "b", "kind": "button", "input": {"type": "ccButton", "channel": 0, "number": 9}, "outputs": [],
                  "rect": {"x": 0, "y": 0, "w": 1, "h": 1}}]}"""));

        assertTrue(onOff.decode(new com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage(0xB0, 9, 0)).isEmpty());
        assertEquals(1, onOff.decode(new com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage(0xB0, 9, 127)).size());
    }

    @Test
    void oneReadingMovesAWheelLessThanAWrap() {
        assertEquals(List.of(new Analog("jog", MidiTemplateCodec.MAX_MOVE)), decode(0xB0, 60, 0x3F), "63 ticks of 4");
    }

    @Test
    void anEncoderStopsAtItsEnds() {
        codec.seed("pan", 250);
        assertEquals(List.of(new Analog("pan", 255)), decode(0xB0, 16, 63));
        codec.seed("pan", 3);
        assertEquals(List.of(new Analog("pan", 0)), decode(0xB0, 16, 127));
    }

    @Test
    void aWheelFollowingALevelStopsAtItsEnds() {
        codec.seed("jog", 2); // seeded: it shows a level, such as a volume
        assertEquals(List.of(new Analog("jog", 0)), decode(0xB0, 60, 0x40 | 2));
    }

    @Test
    void aWheelTurnsEndlessly() {
        for (var i = 0; i < 63; i++) {
            decode(0xB0, 60, 4); // 63 × 16 = 1008: from 0 around to 240
        }
        assertEquals(List.of(new Analog("jog", 4)), decode(0xB0, 60, 5), "240 + 20 wraps to 4");
        assertEquals(List.of(new Analog("jog", 252)), decode(0xB0, 60, 0x40 | 2), "and back down through 0");
    }

    @Test
    void relativeStartsAtZeroUntilSeeded() {
        assertEquals(List.of(new Analog("jog", 4)), decode(0xB0, 60, 1));
    }

    @Test
    void otherChannelIgnored() {
        assertTrue(decode(0xB1, 7, 127).isEmpty());
        assertTrue(decode(0x91, 94, 127).isEmpty());
    }

    // ── encoding ──────────────────────────────────────────────────────────

    @Test
    void faderMotorPitchBend() {
        var out = codec.encodeLevel("fader", 255);

        assertEquals(1, out.size());
        assertArrayEquals(bytes(0xE0, 0x7F, 0x7F), out.getFirst());
    }

    @Test
    void sameAsInputCc14SendsBothHalves() {
        var out = codec.encodeLevel("fine", 255);

        assertEquals(2, out.size());
        assertArrayEquals(bytes(0xB0, 1, 0x7F), out.get(0));
        assertArrayEquals(bytes(0xB0, 33, 0x7F), out.get(1));
    }

    @Test
    void noteLedStates() {
        assertArrayEquals(bytes(0x90, 94, 127), codec.encodeLight("play", LightState.on).getFirst());
        assertArrayEquals(bytes(0x90, 94, 0), codec.encodeLight("play", LightState.off).getFirst());
        assertArrayEquals(bytes(0x90, 94, 1), codec.encodeLight("play", LightState.blink).getFirst());
    }

    @Test
    void ccValueOutput() {
        assertArrayEquals(bytes(0xB0, 48, 127), codec.encodeLevel("offset", 255).getFirst());
        assertArrayEquals(bytes(0xB0, 20, 127), codec.encodeLight("toggle", LightState.on).getFirst());
        assertArrayEquals(bytes(0xB0, 20, 0), codec.encodeLight("toggle", LightState.off).getFirst());
    }

    @Test
    void mackieRingFillsFromLeft() {
        assertArrayEquals(bytes(0xB0, 48, 0x20), codec.encodeLevel("pan", 0).getFirst());
        assertArrayEquals(bytes(0xB0, 48, 0x20 | 6), codec.encodeLevel("pan", 128).getFirst());
        assertArrayEquals(bytes(0xB0, 48, 0x20 | 11), codec.encodeLevel("pan", 255).getFirst());
        assertArrayEquals(bytes(0xB0, 48, 0x20 | 1), codec.encodeLevel("pan", 5).getFirst());
    }

    @Test
    void aMackieMeterSendsItsStripAndLevelAsChannelPressure() {
        assertEquals("d010", hex(codec.encodeMeter("meter", 0)));
        assertEquals("d016", hex(codec.encodeMeter("meter", 128)));
        assertEquals("d01c", hex(codec.encodeMeter("meter", 254)), "nearly full is the top segment, not yet clipping");
    }

    @Test
    void aFullMeterLightsItsClipLightUntilItFalls() {
        assertEquals("d01c d01e", hex(codec.encodeMeter("meter", 255)));
        assertEquals("d01c", hex(codec.encodeMeter("meter", 255)), "already lit");
        assertEquals("d01f d016", hex(codec.encodeMeter("meter", 128)));
    }

    @Test
    void aMeterCanTakeItsLevelAsACc() {
        assertEquals("b05a7f", hex(codec.encodeMeter("ccMeter", 255)));
        assertTrue(MidiTemplateCodec.showsMeter(control("ccMeter")));
    }

    @Test
    void aMeterIsNoLevelOutput() {
        var meter = control("meter");

        assertTrue(MidiTemplateCodec.showsMeter(meter));
        assertFalse(MidiTemplateCodec.showsLevel(meter), "feedback does not move it to a control's level");
    }

    private static MidiTemplate.TemplateControl control(String id) {
        return MidiTemplate.read(TEMPLATE).controls().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    private static String hex(List<byte[]> messages) {
        return String.join(" ", messages.stream().map(java.util.HexFormat.of()::formatHex).toList());
    }

    @Test
    void scribbleLineTwo() {
        var out = codec.encodeText("strip", "Alice");

        assertArrayEquals(bytes(0xF0, 0x00, 0x00, 0x66, 0x14, 0x12, 0x38, 'A', 'l', 'i', 'c', 'e', ' ', ' ', 0xF7), out.getFirst());
    }

    @Test
    void timecodeDigits() {
        var out = codec.encodeText("time", "12");

        assertArrayEquals(bytes(0xB0, 0x40, 0x32), out.get(0));
        assertArrayEquals(bytes(0xB0, 0x41, 0x31), out.get(1));
        assertArrayEquals(bytes(0xB0, 0x42, 0x20), out.get(2));
        assertEquals(10, out.size());
    }

    @Test
    void timecodeLettersAndDot() {
        var out = codec.encodeText("time", "A.");

        assertArrayEquals(bytes(0xB0, 0x40, 0x01 + 0x40), out.get(0));
    }

    @Test
    void aTimeIsShownAsTheDisplaysTemplateHasIt() {
        assertEquals("123456   ", timecode("HHmmss   ", "12:34:56"));
        assertEquals("1234     ", timecode("HHmmss   ", "12:34"), "a time without seconds leaves their digits empty");
        assertEquals("12:34:56", timecode("HH:mm:ss", "12:34:56"));
        assertEquals("12:34", timecode("HH:mm:ss", "12:34"));
        assertEquals("12:34", timecode("HH:mm", "12:34:56"));
        assertEquals("sun 12:34", timecode("HH:mm:ss", "sun 12:34"), "another text is as it is");
        assertEquals("12", timecode("HHmmss   ", "1:2"), "digits without a colon give it no room");
        assertEquals("123456", timecode(null, "12:34:56"));
    }

    @Test
    void aDisplayOfCharactersTakesATimeAsItsTemplateHasIt() {
        var output = "{\"recipe\": \"sysex\", \"pattern\": \"F0 {text:8} F7\"%s}";
        assertEquals("12:34:56", characters(display(output.formatted("")).encodeText("d", "12:34:56").getFirst()));
        assertEquals("12-34-56", characters(display(output.formatted(", \"timeFormat\": \"HH-mm-ss\"")).encodeText("d", "12:34:56").getFirst()));
    }

    @Test
    void theDrawingShowsAColonWhereTheDisplayHasOne() {
        var output = "{\"recipe\": \"mackieTimecode\", \"width\": 5, \"timeFormat\": \"HH:mm\"}";
        assertEquals(List.of(0x06, 0x5B, 0x100, 0x4F, 0x66), display(output).shownText("d", "12:34").digits());
    }

    private static String timecode(@Nullable String format, String text) {
        var output = "{\"recipe\": \"mackieTimecode\", \"width\": 12" + (format == null ? "" : ", \"timeFormat\": \"" + format + "\"") + "}";
        var sent = display(output).encodeText("d", text);
        var shown = new StringBuilder();
        sent.forEach(m -> shown.insert(0, (char) (m[2] < 0x20 ? m[2] + 0x60 : m[2])));
        return shown.toString().stripLeading();
    }

    private static String characters(byte[] sysex) {
        return new String(sysex, 1, sysex.length - 2, StandardCharsets.US_ASCII);
    }

    private static MidiTemplateCodec display(String output) {
        return new MidiTemplateCodec(MidiTemplate.read("""
                { "formatVersion": 1, "id": "t", "name": "T", "layout": { "width": 10, "height": 10 }, "controls": [
                  { "id": "d", "kind": "segmentDisplay", "outputs": [ %s ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } } ] }""".formatted(output)));
    }

    @Test
    void sysexPatternSlots() {
        assertArrayEquals(bytes(0xF0, 0x7D, 0x01, 0x00, 'H', 'i', ' ', 0xF7), codec.encodeText("custom", "Hi").getFirst());
        assertArrayEquals(bytes(0xF0, 0x7D, 0x01, 0x7F, ' ', ' ', ' ', 0xF7), codec.encodeLevel("custom", 255).getFirst());
    }

    @Test
    void aSysexPatternTakesALineForEachTextSlot() {
        assertArrayEquals(bytes(0xF0, 0x7D, 'A', 'b', ' ', 'C', 'd', 0xF7), codec.encodeText("twoLines", "Ab\nCd").getFirst());
        assertArrayEquals(bytes(0xF0, 0x7D, 'A', 'b', ' ', ' ', ' ', 0xF7), codec.encodeText("twoLines", "Ab").getFirst());
        assertEquals(2, MidiTemplateCodec.textLines(control("twoLines")));
        assertEquals(2, MidiTemplateCodec.textColumns(control("twoLines")), "the shortest line");
    }

    @Test
    void sevenSegmentDigitsAreAtTheRightWithTheirDots() {
        // 1. 2 3.  are digits 7 to 9: the first dot is the last bit of the first dots byte, the third dot in the second one
        assertArrayEquals(bytes(0xF0, 0x7D, 0, 0, 0, 0, 0, 0, 0x06, 0x5B, 0x4F, 0x40, 0x02, 0xF7), codec.encodeText("digits", "1.23.").getFirst());
        assertArrayEquals(bytes(0xF0, 0x7D, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xF7), codec.encodeText("digits", "").getFirst());
        assertEquals(9, MidiTemplateCodec.textWidth(control("digits")));
        assertEquals(1, MidiTemplateCodec.textLines(control("digits")));
    }

    @Test
    void whatADisplayShowsIsCutAndPaddedAsItIsSent() {
        assertEquals(List.of("Abc", "D "), codec.shownText("twoLines", "Abcd\nD").lines());
        assertEquals(List.of("Discord"), codec.shownText("strip", "Discord music").lines());
        assertTrue(codec.shownText("strip", "x").digits().isEmpty());
    }

    @Test
    void whatASegmentDisplayShowsAreItsDigitsAtTheRight() {
        assertEquals(List.of(0, 0, 0, 0, 0, 0, 0x86, 0x5B, 0xCF), codec.shownText("digits", "1.23.").digits());
        assertEquals(List.of(0, 0, 0, 0, 0, 0, 0, 0, 0x06, 0x5B), codec.shownText("time", "12").digits());
    }

    @Test
    void aReportedPositionComesBackAsItWasSent() {
        for (var sent = 0; sent <= 127; sent++) {
            var position = ((Analog) decode(0xB0, 7, sent).getFirst()).value();
            assertArrayEquals(bytes(0xB0, 7, sent), codec.encodeLevel("knob", position).getFirst());
        }
    }

    @Test
    void nonAsciiFolded() {
        var out = codec.encodeText("strip", "Zoë");

        assertEquals('Z', out.getFirst()[7]);
        assertEquals('o', out.getFirst()[8]);
        assertEquals('e', out.getFirst()[9]);
    }

    @Test
    void unknownControlEncodesNothing() {
        assertTrue(codec.encodeLevel("nope", 1).isEmpty());
        assertTrue(codec.encodeText("knob", "x").isEmpty());
    }
}
