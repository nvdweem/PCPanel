package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MidiTemplateValidatorTest {
    private static String problems(String json) {
        return String.join("\n", MidiTemplateValidator.problems(MidiTemplate.read(json)));
    }

    private static String template(String controls) {
        return """
                {"formatVersion": 1, "id": "t", "name": "T", "layout": {"width": 100, "height": 100}, "controls": [%s]}""".formatted(controls);
    }

    private static final String RECT = "\"rect\": {\"x\": 0, \"y\": 0, \"w\": 1, \"h\": 1}";

    @Test
    void aSysexPatternIsOneWholeMessage() {
        var result = problems(template("{\"id\": \"d\", \"kind\": \"display\", \"outputs\": [{\"recipe\": \"sysex\", \"pattern\": \"F0 80 {text:7}\"}], " + RECT + "}"));

        assertTrue(result.contains("F0") && result.contains("F7"), result);
    }

    @Test
    void twoControlsCannotListenToTheSameMessage() {
        var result = problems(template("""
                {"id": "a", "kind": "button", "input": {"type": "note", "channel": 0, "number": 5}, "outputs": [], %1$s},
                {"id": "b", "kind": "pad", "input": {"type": "note", "channel": 0, "number": 5}, "outputs": [], %1$s}""".formatted(RECT)));

        assertTrue(result.contains("'b'") && result.contains("'a'"), result);
    }

    @Test
    void aStepAndOutputValuesStayInRange() {
        var result = problems(template("""
                {"id": "e", "kind": "encoder", "input": {"type": "cc", "channel": 0, "number": 5, "encoding": "signMagnitude", "step": 200},
                 "outputs": [{"recipe": "noteLed", "on": 300}], %s}""".formatted(RECT)));

        assertTrue(result.contains("step"), result);
        assertTrue(result.contains("300"), result);
    }
}
