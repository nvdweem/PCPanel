package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.Analog;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.Button;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;

class XTouchOneMidiRelTemplateTest {
    private static MidiTemplate template(String id) {
        return new MidiTemplateRegistry("midi-templates", Path.of("target", "no-user-templates")).find(id).orElseThrow();
    }

    private final MidiTemplate template = template("behringer-x-touch-one-midirel");
    private final MidiTemplateCodec codec = new MidiTemplateCodec(template);

    private static String hex(List<byte[]> messages) {
        return messages.stream().map(HexFormat.of()::formatHex).collect(Collectors.joining(" "));
    }

    @Test
    void shipsAndValidates() {
        assertEquals(List.of(), MidiTemplateValidator.problems(template));
    }

    @Test
    void theDeviceSwitchesNothingByItself() {
        assertNull(template.mackieStrip());
        assertEquals(List.of(), template.functions());
    }

    @Test
    void masterSelectAndTheArrowsAreButtonsWithALight() {
        assertEquals(List.of(new Button("master", true)), codec.decode(new MidiMessage(0x90, 2, 127)));
        assertEquals(List.of(new Button("select", true)), codec.decode(new MidiMessage(0x90, 3, 127)));
        assertEquals(List.of(new Button("channel-left", true)), codec.decode(new MidiMessage(0x90, 27, 127)));
        assertEquals(List.of(new Button("channel-right", false)), codec.decode(new MidiMessage(0x90, 28, 0)));
        assertEquals("90027f", hex(codec.encodeLight("master", LightState.on)));
        assertEquals("900340", hex(codec.encodeLight("select", LightState.blink)));
    }

    @Test
    void everyNoteOfThePanelIsAButton() {
        var pressed = IntStream.rangeClosed(0, 34).mapToObj(n -> codec.decode(new MidiMessage(0x90, n, 127))).toList();

        assertTrue(pressed.stream().allMatch(e -> e.size() == 1));
        assertEquals(35, pressed.stream().distinct().count());
    }

    @Test
    void theDialsTurnUpClockwiseAndTheFaderIsOneControl() {
        assertEquals(new Analog("fader", 255), codec.decode(new MidiMessage(0xB0, 70, 127)).getFirst());
        assertEquals(1, ((Analog) codec.decode(new MidiMessage(0xB0, 80, 65)).getFirst()).ticks());
        assertEquals(-1, ((Analog) codec.decode(new MidiMessage(0xB0, 88, 1)).getFirst()).ticks());
    }

    @Test
    void theDisplaysTakeOneMessageEach() {
        assertEquals("f0002032414c0007" + "416c6963652020" + "4d757465642020" + "f7", hex(codec.encodeText("display", "Alice\nMuted")));
        assertEquals("f00020324137" + "000000" + "065b4f666d7d" + "000000" + "0000f7", hex(codec.encodeText("timecode", " 123456   ")));
    }

    @Test
    void aTimeStandsAtItsPlacesHoweverItIsWritten() {
        var inPlace = hex(codec.encodeText("timecode", " 123456   "));
        assertEquals(inPlace, hex(codec.encodeText("timecode", "12:34:56")));
        assertEquals(hex(codec.encodeText("timecode", " 1234     ")), hex(codec.encodeText("timecode", "12:34")));
        assertEquals(hex(codec.encodeText("timecode", " 90507   ")), hex(codec.encodeText("timecode", "9:05:07")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, value = {
            "12:34:56|   123456   ", "12:34:56123|   123456123", "1112:34:56123| 11123456123", "11 12:34:56123|11 123456123", "11 12:34:56|11 123456   ",
            "11 12:34|11 1234     ", "12:34 A|   1234 A   ", "12:34:56 12345|   123456 12", "123456 12:34:56|56 123456   ", "12:34:56.7|   123456.7  " })
    void theTimeStaysInPlaceWhateverIsAroundIt(String text, String digits) {
        assertEquals(hex(codec.encodeText("timecode", digits)), hex(codec.encodeText("timecode", text)));
        assertEquals(codec.shownText("timecode", digits), codec.shownText("timecode", text));
    }

    @Test
    void aTimeStandsAtItsPlacesInMackieModeToo() {
        var mackie = new MidiTemplateCodec(template("behringer-x-touch-one-mc"));
        assertEquals(hex(mackie.encodeText("timecode", " 123456   ")), hex(mackie.encodeText("timecode", "12:34:56")));
    }

    @Test
    void theMeterTakesAMessagePerLitLed() {
        assertEquals("b05a00", hex(codec.encodeMeterLeds("meter", 0)));
        assertEquals("b05a10 b05a20 b05a30 b05a40", hex(codec.encodeMeterLeds("meter", 128)));
        assertEquals("b05a10 b05a20 b05a30 b05a40 b05a50 b05a60 b05a70 b05a7f", hex(codec.encodeMeterLeds("meter", 255)));
        assertEquals("", hex(codec.encodeMeter("meter", 255)));
    }

    @Test
    void actionsStayWhenChangingFromTheMackieTemplate() {
        var mackie = template("behringer-x-touch-one-mc").controls().stream().collect(Collectors.toMap(TemplateControl::id, TemplateControl::kind));

        template.controls().forEach(c -> assertEquals(mackie.get(c.id()), c.kind(), c.id()));
    }
}
