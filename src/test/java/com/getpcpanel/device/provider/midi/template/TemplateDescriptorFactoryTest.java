package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.LinkedHashMap;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.descriptor.LightColorModel;

class TemplateDescriptorFactoryTest {
    private static final String TEMPLATE = """
            {
              "formatVersion": 1, "id": "tpl", "name": "Tpl",
              "layout": { "width": 100, "height": 100 },
              "controls": [
                { "id": "fader", "kind": "fader", "label": "Fader", "input": { "type": "pitchBend", "channel": 0, "number": 0 },
                  "outputs": [ { "recipe": "sameAsInput" } ], "rect": { "x": 1, "y": 2, "w": 3, "h": 4 } },
                { "id": "jog", "kind": "wheel", "input": { "type": "cc", "channel": 0, "number": 60, "encoding": "signMagnitude" },
                  "outputs": [], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "play", "kind": "button", "label": "Play", "input": { "type": "note", "channel": 0, "number": 94 },
                  "outputs": [ { "recipe": "noteLed" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "touch", "kind": "touch", "input": { "type": "note", "channel": 0, "number": 104 },
                  "outputs": [], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } },
                { "id": "strip", "kind": "display", "outputs": [ { "recipe": "mackieScribble" } ], "rect": { "x": 0, "y": 0, "w": 1, "h": 1 } }
              ]
            }
            """;

    private static MidiTemplate template() {
        return MidiTemplate.read(TEMPLATE);
    }

    @Test
    void aKnobWithoutAMessageForItsPressStillHasOne() {
        var t = MidiTemplate.read("""
                {"formatVersion": 1, "id": "t", "name": "T", "layout": {"width": 10, "height": 10}, "controls": [
                  {"id": "k", "kind": "knob", "pressable": true, "outputs": [], "rect": {"x": 0, "y": 0, "w": 1, "h": 1}},
                  {"id": "e", "kind": "encoder", "outputs": [], "rect": {"x": 0, "y": 0, "w": 1, "h": 1}}]}""");

        var d = TemplateDescriptorFactory.build("midi", "T", t, new LinkedHashMap<>());

        assertTrue(d.analogInputs().getFirst().hasButton());
        assertEquals(1, d.digitalInputs().size());
        assertTrue(d.layout().items().getFirst().silent()); // on a MIDI device it does nothing until it is given a message
        assertTrue(d.layout().items().get(1).steps());
    }

    @Test
    void decorationsReachTheLayoutWithoutTheirPictures() throws Exception {
        var t = MidiTemplate.read("""
                {"formatVersion": 1, "id": "tpl", "name": "Tpl",
                 "layout": {"width": 100, "height": 100, "decorations": [
                   {"kind": "text", "text": "SELECT", "color": "#A0B1C2", "size": 3, "align": "end", "rect": {"x": 1, "y": 2, "w": 30, "h": 4}},
                   {"kind": "image", "image": "data:image/png;base64,iVBORw0KGgo=", "rect": {"x": 0, "y": 50, "w": 20, "h": 20}}]},
                 "controls": [{"id": "pan", "kind": "encoder", "ringLeds": 13, "input": {"type": "cc", "channel": 0, "number": 16, "encoding": "signMagnitude"},
                               "outputs": [], "rect": {"x": 10, "y": 10, "w": 10, "h": 10}},
                              {"id": "rec", "kind": "button", "hideLabel": true, "buttonColor": "#C8CCD2", "lightColor": "#FF5A5A", "input": {"type": "note", "channel": 0, "number": 95},
                               "outputs": [], "rect": {"x": 40, "y": 40, "w": 10, "h": 10}},
                              {"id": "meter", "kind": "meter", "segments": 8, "follows": "pan",
                               "outputs": [{"recipe": "mackieMeter", "number": 0}], "rect": {"x": 60, "y": 40, "w": 2, "h": 10}},
                              {"id": "lcd", "kind": "display", "inLight": {"background": "#C3D2FC", "text": "#1A2F86"},
                               "outputs": [], "rect": {"x": 70, "y": 40, "w": 20, "h": 10}}]}""");

        var layout = TemplateDescriptorFactory.build("midi", "X", t, new LinkedHashMap<>()).layout();

        assertNotNull(layout);
        assertEquals(2, layout.decorations().size());
        var text = layout.decorations().getFirst();
        assertEquals("text", text.kind());
        assertEquals("SELECT", text.text());
        assertEquals("#A0B1C2", text.color());
        assertEquals(3.0, text.size());
        assertEquals("end", text.align());
        assertEquals(1, layout.decorations().get(1).index()); // the picture is found by its place in the template
        assertNotNull(layout.decorations().get(1).picture());
        assertEquals(13, layout.items().getFirst().ringLeds());
        assertTrue(layout.items().get(1).hideLabel());
        assertEquals("#C8CCD2", layout.items().get(1).buttonColor());
        assertEquals("#FF5A5A", layout.items().get(1).lightColor());
        assertEquals(new DeviceLayout.DisplayColors("#C3D2FC", "#1A2F86"), layout.items().get(3).inLight());
        assertEquals(8, layout.items().get(2).segments());
        assertEquals(layout.items().getFirst().index(), layout.items().get(2).follows(), "a meter knows the control whose level it shows");
        assertFalse(new tools.jackson.databind.ObjectMapper().writeValueAsString(layout).contains("base64"), "a device's saved layout holds no picture");
    }

    @Test
    void faderBecomesSliderWithMotorOutput() {
        var d = TemplateDescriptorFactory.build("midi", "X", template(), new LinkedHashMap<>());

        var fader = d.analogInputs().stream().filter(a -> a.id().equals("fader")).findFirst().orElseThrow();
        assertEquals(AnalogKind.SLIDER, fader.kind());
        assertEquals("Fader", fader.label());
        assertEquals(1, d.analogOutputs().size());
        assertEquals(fader.index(), d.analogOutputs().getFirst().index());
        assertEquals("midi-template:tpl", d.deviceKindId());
    }

    @Test
    void anLedRingIsALevelOutputNotALight() {
        var xtouch = new MidiTemplateRegistry("midi-templates", java.nio.file.Path.of("target", "no-user-templates")).find("behringer-x-touch-one-mc").orElseThrow();
        var d = TemplateDescriptorFactory.build("midi", "X", xtouch, new LinkedHashMap<>());

        assertTrue(d.analogOutputs().stream().anyMatch(o -> o.id().equals("pan")), "the encoder's ring");
        assertTrue(d.lightOutputs().stream().noneMatch(l -> l.id().equals("pan")));
        assertTrue(d.analogOutputs().stream().anyMatch(o -> o.id().equals("fader")));
    }

    @Test
    void wheelIsEncoder() {
        var d = TemplateDescriptorFactory.build("midi", "X", template(), new LinkedHashMap<>());

        assertEquals(AnalogKind.ENCODER, d.analogInputs().stream().filter(a -> a.id().equals("jog")).findFirst().orElseThrow().kind());
    }

    @Test
    void buttonsAreStandaloneDigitalInputsWithLights() {
        var d = TemplateDescriptorFactory.build("midi", "X", template(), new LinkedHashMap<>());

        assertEquals(2, d.digitalInputs().size());
        assertTrue(d.digitalInputs().stream().allMatch(b -> b.standalone()));
        var light = d.lightOutputs().stream().filter(l -> l.id().equals("play")).findFirst().orElseThrow();
        assertEquals(LightColorModel.MONOCHROME, light.colorModel());
    }

    @Test
    void layoutCarriesEveryControl() {
        var d = TemplateDescriptorFactory.build("midi", "X", template(), new LinkedHashMap<>());

        assertNotNull(d.layout());
        assertEquals(5, d.layout().items().size());
        var fader = d.layout().items().getFirst();
        assertEquals("fader", fader.kind());
        assertEquals(2, fader.y());
        assertEquals("strip", d.layout().items().getLast().controlId());
    }

    @Test
    void noIndexShared() {
        var d = TemplateDescriptorFactory.build("midi", "X", template(), new LinkedHashMap<>());

        var seen = new HashSet<Integer>();
        d.layout().items().forEach(i -> assertTrue(seen.add(i.index()), "index " + i.index() + " used twice"));
    }

    @Test
    void indicesStableAcrossTemplateEdits() {
        var map = new LinkedHashMap<String, Integer>();
        TemplateDescriptorFactory.build("midi", "X", template(), map);
        var playIndex = map.get("play");
        var maxBefore = map.values().stream().mapToInt(Integer::intValue).max().orElseThrow();

        var t = template();
        var added = new MidiTemplate.TemplateControl("new", MidiTemplate.ControlKind.button, null,
                new MidiTemplate.InputBinding(MidiTemplate.InputType.note, 0, 1, null, null, null), java.util.List.of(),
                new MidiTemplate.Rect(0, 0, 1, 1, null));
        var controls = new java.util.ArrayList<MidiTemplate.TemplateControl>();
        controls.add(added);
        t.controls().stream().filter(c -> !c.id().equals("jog")).forEach(controls::add);
        var edited = new MidiTemplate(t.formatVersion(), t.id(), t.name(), null, null, null, controls, t.layout(), null);
        var d = TemplateDescriptorFactory.build("midi", "X", edited, map);

        assertEquals(playIndex, map.get("play"));
        assertEquals(maxBefore + 1, map.get("new"));
        assertTrue(map.containsKey("jog"), "a removed control keeps its entry");
        assertFalse(d.analogInputs().stream().anyMatch(a -> a.id().equals("jog")));
    }
}
