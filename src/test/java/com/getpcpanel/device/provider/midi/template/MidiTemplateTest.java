package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe;

class MidiTemplateTest {
    static final String MINIMAL = """
            {
              "formatVersion": 1,
              "id": "test-device",
              "name": "Test device",
              "match": { "portName": "Test" },
              "layout": { "width": 100, "height": 200 },
              "controls": [
                { "id": "fader", "kind": "fader", "label": "Fader",
                  "input": { "type": "pitchBend", "channel": 0, "number": 0 },
                  "outputs": [ { "recipe": "sameAsInput" } ],
                  "rect": { "x": 10, "y": 10, "w": 20, "h": 150 } },
                { "id": "play", "kind": "button", "label": "Play",
                  "input": { "type": "note", "channel": 0, "number": 94 },
                  "outputs": [ { "recipe": "noteLed" } ],
                  "rect": { "x": 50, "y": 10, "w": 20, "h": 10 } }
              ]
            }
            """;

    @Test
    void readsMinimalTemplate() {
        var t = MidiTemplate.read(MINIMAL);

        assertEquals("test-device", t.id());
        assertEquals(2, t.controls().size());
        var fader = t.controls().getFirst();
        assertEquals(ControlKind.fader, fader.kind());
        assertEquals(InputType.pitchBend, fader.input().type());
        assertEquals(OutputRecipe.sameAsInput, fader.outputs().getFirst().recipe());
        assertTrue(MidiTemplateValidator.problems(t).isEmpty(), () -> MidiTemplateValidator.problems(t).toString());
    }

    @Test
    void roundTripsThroughJson() {
        var t = MidiTemplate.read(MINIMAL);

        assertEquals(t, MidiTemplate.read(t.write()));
    }

    @Test
    void unknownFieldsIgnored() {
        var t = MidiTemplate.read(MINIMAL.replace("\"formatVersion\": 1,", "\"formatVersion\": 1, \"future\": {\"x\": 1},"));

        assertEquals("test-device", t.id());
    }

    @Test
    void invalidTemplatesAreReported() {
        var json = """
                {
                  "formatVersion": 1, "id": "bad", "name": "Bad",
                  "layout": { "width": 100, "height": 100 },
                  "controls": [
                    { "id": "a", "kind": "fader", "outputs": [], "rect": { "x": 0, "y": 0, "w": 10, "h": 10 } },
                    { "id": "a", "kind": "button", "input": { "type": "note", "channel": 0, "number": 1, "encoding": "signMagnitude" },
                      "outputs": [], "rect": { "x": 0, "y": 0, "w": 10, "h": 10 } },
                    { "id": "c", "kind": "button", "input": { "type": "note", "channel": 16, "number": 1 },
                      "outputs": [], "rect": { "x": 0, "y": 0, "w": 10, "h": 10 } },
                    { "id": "d", "kind": "display", "input": { "type": "note", "channel": 0, "number": 1 },
                      "outputs": [ { "recipe": "mackieScribble" } ], "rect": { "x": 0, "y": 0, "w": 10, "h": 10 } }
                  ]
                }
                """;

        var problems = MidiTemplateValidator.problems(MidiTemplate.read(json));

        assertTrue(problems.stream().anyMatch(p -> p.contains("duplicate") && p.contains("'a'")), problems::toString);
        assertTrue(problems.stream().anyMatch(p -> p.contains("'a'") && p.contains("input")), problems::toString);
        assertTrue(problems.stream().anyMatch(p -> p.contains("encoding")), problems::toString);
        assertTrue(problems.stream().anyMatch(p -> p.contains("'c'") && p.contains("channel")), problems::toString);
        assertTrue(problems.stream().anyMatch(p -> p.contains("'d'") && p.contains("no input")), problems::toString);
    }

    @Test
    void outsideLayoutIsReported() {
        var t = MidiTemplate.read(MINIMAL.replace("\"w\": 20, \"h\": 150", "\"w\": 20, \"h\": 500"));

        assertTrue(MidiTemplateValidator.problems(t).stream().anyMatch(p -> p.contains("'fader'") && p.contains("layout")));
    }
}
