package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.LinkedHashMap;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.descriptor.AnalogKind;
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
                new MidiTemplate.InputBinding(MidiTemplate.InputType.note, 0, 1, null, null), java.util.List.of(),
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
