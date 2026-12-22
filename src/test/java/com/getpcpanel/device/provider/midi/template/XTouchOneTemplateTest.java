package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.Analog;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.Button;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;

class XTouchOneTemplateTest {
    private static final String ID = "behringer-x-touch-one-mc";

    private static MidiTemplate template() {
        return new MidiTemplateRegistry("midi-templates", Path.of("target", "no-user-templates")).find(ID).orElseThrow();
    }

    @Test
    void theEncoderIsPressedLikeAPcPanelKnob() {
        var t = template();
        assertTrue(t.controls().stream().noneMatch(c -> c.id().equals("pan-push")));
        assertEquals(List.of(new Button("pan", true)), new MidiTemplateCodec(t).decode(new MidiMessage(0x90, 35, 127)));

        var d = TemplateDescriptorFactory.build("midi", "X", t, new java.util.LinkedHashMap<>());
        var dial = d.analogInputs().stream().filter(a -> a.id().equals("pan")).findFirst().orElseThrow();
        var press = d.digitalInputs().stream().filter(a -> a.id().equals("pan")).findFirst().orElseThrow();
        assertTrue(dial.hasButton());
        assertEquals(dial.index(), press.index());
        assertTrue(!press.standalone());
    }

    @Test
    void transportAndNavigationShowIcons() {
        var d = TemplateDescriptorFactory.build("midi", "X", template(), new java.util.LinkedHashMap<>());
        var icons = d.layout().items().stream().filter(i -> i.icon() != null)
                     .collect(java.util.stream.Collectors.toMap(com.getpcpanel.device.descriptor.DeviceLayout.Item::controlId, i -> i.icon()));

        assertEquals("play", icons.get("play"));
        assertEquals("rewind", icons.get("rewind"));
        assertEquals("chevron-up", icons.get("up"));
        assertEquals("zoom-in", icons.get("zoom"));
    }

    @Test
    void theDisplayStripIsAssignmentSoloAndTime() {
        var codec = new MidiTemplateCodec(template());

        var assignment = codec.encodeText("assignment", "FO");
        assertEquals(2, assignment.size());
        assertEquals("b04a0f b04b06", hex(assignment), "rightmost character first, from CC 74");
        assertEquals("90737f", hex(codec.encodeLight("solo-light", MidiTemplateCodec.LightState.on)));
        assertEquals(10, codec.encodeText("timecode", "1").size());
    }

    private static String hex(java.util.List<byte[]> messages) {
        return messages.stream().map(java.util.HexFormat.of()::formatHex).collect(java.util.stream.Collectors.joining(" "));
    }

    @Test
    void shipsAndValidates() {
        assertTrue(MidiTemplateValidator.problems(template()).isEmpty());
    }

    @Test
    void selectAndTheChannelArrowsHaveNoLightOfTheirOwn() {
        var lit = template().controls().stream()
                            .filter(c -> c.kind() == ControlKind.button && c.outputs().stream().anyMatch(o -> o.recipe() == OutputRecipe.noteLed))
                            .count();

        assertEquals(30, lit);
    }

    @Test
    void masterSendsNothingAndPutsTheFaderOnChannelNine() {
        var t = template();
        var master = t.controls().stream().filter(c -> c.id().equals("master")).findFirst().orElseThrow();
        assertEquals(null, master.input(), "pressing Master sends no message; the device switches by itself");
        assertEquals(List.of("master"), t.functions());

        var codec = new MidiTemplateCodec(t);
        assertEquals(List.of(new Analog("master-fader", 127)), codec.decode(new MidiMessage(0xE8, 0x00, 0x40)));

        var layout = TemplateDescriptorFactory.build("midi", "X", t, new java.util.LinkedHashMap<>()).layout();
        assertEquals(List.of(new com.getpcpanel.device.descriptor.DeviceLayout.Function("normal", "Normal"),
                new com.getpcpanel.device.descriptor.DeviceLayout.Function("master", "Master")), layout.functions());
        var items = layout.items().stream().collect(java.util.stream.Collectors.toMap(
                com.getpcpanel.device.descriptor.DeviceLayout.Item::controlId, i -> i));
        assertTrue(items.get("master").silent());
        assertEquals("normal", items.get("fader").worksIn());
        assertEquals("master", items.get("master-fader").worksIn());
    }

    @Test
    void suggestedForItsPort() {
        var registry = new MidiTemplateRegistry("midi-templates", Path.of("target", "no-user-templates"));

        assertEquals(ID, registry.suggestionsFor("X-Touch One").getFirst().id());
    }

    @Test
    void decodesFaderTouchAndJog() {
        var codec = new MidiTemplateCodec(template());

        assertEquals(List.of(new Analog("fader", 127)), codec.decode(new MidiMessage(0xE3, 0x00, 0x40)));
        assertEquals(List.of(new Button("fader-touch", true)), codec.decode(new MidiMessage(0x90, 107, 127)));
        codec.seed("jog", 100);
        assertEquals(List.of(new Analog("jog", 102, 1)), codec.decode(new MidiMessage(0xB0, 60, 1)));
        assertEquals(List.of(new Button("play", true)), codec.decode(new MidiMessage(0x90, 94, 127)));
    }

    @Test
    void encodesMotorLedAndDisplay() {
        var codec = new MidiTemplateCodec(template());

        assertArrayEquals(new byte[] { (byte) 0xE3, 0x7F, 0x7F }, codec.encodeLevel("fader", 255).getFirst());
        assertArrayEquals(new byte[] { (byte) 0x90, 19, 127 }, codec.encodeLight("mute", LightState.on).getFirst());
        var text = codec.encodeText("display", "PCPanel");
        assertEquals(2, text.size(), "both lines of the strip");
        assertEquals('P', text.getFirst()[7]);
    }

    @Test
    void eachLineOfTheTextGoesToItsOwnLine() {
        var text = new MidiTemplateCodec(template()).encodeText("display", "Alice\nMuted");

        assertEquals('A', text.getFirst()[7]);
        assertEquals(21, text.getFirst()[6], "the fourth strip of the first line");
        assertEquals('M', text.get(1)[7]);
        assertEquals(0x38 + 21, text.get(1)[6], "the fourth strip of the second line");
    }

    @Test
    void theChannelArrowsAndSelectAreThreeButtons() {
        var codec = new MidiTemplateCodec(template());

        // kept on the fourth strip, the device selects the one before or after it, or that one itself
        assertEquals(List.of(new Button("channel-left", true)), codec.decode(new MidiMessage(0x90, 26, 127)));
        assertEquals(List.of(new Button("select", true)), codec.decode(new MidiMessage(0x90, 27, 127)));
        assertEquals(List.of(new Button("channel-right", true)), codec.decode(new MidiMessage(0x90, 28, 127)));
        assertEquals(3, template().mackieStrip());
    }
}
