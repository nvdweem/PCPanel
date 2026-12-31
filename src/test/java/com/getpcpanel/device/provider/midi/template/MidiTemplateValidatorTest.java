package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    private static String withDecorations(String decorations) {
        return """
                {"formatVersion": 1, "id": "t", "name": "T", "layout": {"width": 100, "height": 100, "decorations": [%s]}, "controls": []}"""
                .formatted(decorations);
    }

    private static final String PNG = "data:image/png;base64,iVBORw0KGgo=";

    @Test
    void aDecorationPictureIsEmbedded() {
        assertEquals("", problems(withDecorations("{\"kind\": \"image\", \"image\": \"" + PNG + "\", " + RECT + "}")));
        assertEquals("", problems(withDecorations("{\"kind\": \"image\", \"image\": \"data:image/svg+xml;base64,PHN2Zy8+\", " + RECT + "}")));
        for (var image : new String[] { "https://example.com/a.png", "data:text/html;base64,PGI+", "data:image/png,<svg>", "" }) {
            var result = problems(withDecorations("{\"kind\": \"image\", \"image\": \"" + image + "\", " + RECT + "}"));
            assertTrue(result.contains("picture"), image + " → " + result);
        }
    }

    @Test
    void aDecorationPictureHasALimit() {
        var big = "data:image/png;base64," + "A".repeat(MidiTemplateValidator.MAX_IMAGE_LENGTH);

        assertTrue(problems(withDecorations("{\"kind\": \"image\", \"image\": \"" + big + "\", " + RECT + "}")).contains("picture"));
    }

    @Test
    void onlyAPictureDecorationCarriesAPicture() {
        assertTrue(problems(withDecorations("{\"kind\": \"text\", \"text\": \"A\", \"image\": \"" + PNG + "\", " + RECT + "}")).contains("picture"));
    }

    @Test
    void aTextDecorationHasShortText() {
        assertTrue(problems(withDecorations("{\"kind\": \"text\", " + RECT + "}")).contains("text"));
        assertTrue(problems(withDecorations("{\"kind\": \"text\", \"text\": \"" + "x".repeat(65) + "\", " + RECT + "}")).contains("text"));
        assertEquals("", problems(withDecorations("{\"kind\": \"text\", \"text\": \"SELECT\", \"color\": \"#A0B1C2\", " + RECT + "}")));
    }

    @Test
    void aTextSizeFitsTheLayoutAndAlignsLeftCenterOrRight() {
        assertEquals("", problems(withDecorations("{\"kind\": \"text\", \"text\": \"A\", \"size\": 4, \"align\": \"start\", " + RECT + "}")));
        assertTrue(problems(withDecorations("{\"kind\": \"text\", \"text\": \"A\", \"size\": 0, " + RECT + "}")).contains("size"));
        assertTrue(problems(withDecorations("{\"kind\": \"text\", \"text\": \"A\", \"size\": 500, " + RECT + "}")).contains("size"));
        assertTrue(problems(withDecorations("{\"kind\": \"text\", \"text\": \"A\", \"align\": \"justify\", " + RECT + "}")).contains("align"));
    }

    @Test
    void aDecorationColorIsAHexColor() {
        assertTrue(problems(withDecorations("{\"kind\": \"text\", \"text\": \"A\", \"color\": \"red;background:url(x)\", " + RECT + "}")).contains("color"));
    }

    @Test
    void aDecorationLiesInsideTheLayout() {
        var result = problems(withDecorations("{\"kind\": \"text\", \"text\": \"A\", \"rect\": {\"x\": 90, \"y\": 0, \"w\": 20, \"h\": 5}}"));

        assertTrue(result.contains("outside"), result);
    }

    @Test
    void aControlsColorsAreHexColors() {
        var button = "{\"id\": \"b\", \"kind\": \"button\", \"buttonColor\": \"#C8CCD2\", \"lightColor\": \"%s\", \"input\": {\"type\": \"note\", \"channel\": 0, \"number\": 16}, "
                + "\"outputs\": [], " + RECT + "}";
        assertEquals("", problems(template(button.formatted("#5BD17A"))));
        assertTrue(problems(template(button.formatted("green"))).contains("color"));
    }

    @Test
    void onlyADisplayHasColorsForTheLightTheme() {
        var control = "{\"id\": \"d\", \"kind\": \"%s\", \"inLight\": {\"background\": \"%s\", \"text\": \"#1A2F86\"}, "
                + "\"outputs\": [{\"recipe\": \"mackieScribble\", \"number\": 0}], " + RECT + "}";
        assertEquals("", problems(template(control.formatted("display", "#C3D2FC"))));
        assertTrue(problems(template(control.formatted("display", "blue"))).contains("color"));
        assertTrue(problems(template(control.formatted("button", "#C3D2FC"))).contains("only a display"));
    }

    @Test
    void aRingHasThreeToThirtyTwoLedsOnARoundControl() {
        var knob = "{\"id\": \"k\", \"kind\": \"encoder\", \"input\": {\"type\": \"cc\", \"channel\": 0, \"number\": 16, \"encoding\": \"signMagnitude\"}, "
                + "\"outputs\": [], \"ringLeds\": %d, " + RECT + "}";
        assertEquals("", problems(template(knob.formatted(13))));
        assertTrue(problems(template(knob.formatted(2))).contains("LED"));
        assertTrue(problems(template(knob.formatted(33))).contains("LED"));
        assertTrue(problems(template("{\"id\": \"b\", \"kind\": \"button\", \"ringLeds\": 11, \"outputs\": [], " + RECT + "}")).contains("LED"));
    }

    @Test
    void aControlMaySendAndShowNothing() {
        assertEquals("", problems(template("{\"id\": \"b\", \"kind\": \"button\", \"outputs\": [], " + RECT + "}")));
        for (var kind : new String[] { "fader", "knob", "encoder", "wheel", "pad", "display", "segmentDisplay", "led", "meter" }) {
            assertEquals("", problems(template("{\"id\": \"f\", \"kind\": \"" + kind + "\", \"outputs\": [], " + RECT + "}")), kind);
        }
    }

    @Test
    void aMessageThatIsThereIsStillChecked() {
        assertTrue(problems(template("{\"id\": \"f\", \"kind\": \"fader\", \"input\": {\"type\": \"cc\", \"channel\": 16, \"number\": 1}, \"outputs\": [], " + RECT + "}")).contains("channel 16"));
    }

    @Test
    void onlyAKnobIsPressable() {
        assertEquals("", problems(template("{\"id\": \"k\", \"kind\": \"knob\", \"pressable\": true, \"outputs\": [], " + RECT + "}")));
        assertTrue(problems(template("{\"id\": \"f\", \"kind\": \"fader\", \"pressable\": true, \"outputs\": [], " + RECT + "}")).contains("not pressable"));
    }

    @Test
    void aControlWorksInAFunctionAButtonMakes() {
        var master = "{\"id\": \"m\", \"kind\": \"button\", \"switchesTo\": \"%s\", \"outputs\": [], " + RECT + "}";
        var fader = "{\"id\": \"f\", \"kind\": \"fader\", \"worksIn\": \"%s\", \"input\": {\"type\": \"pitchBend\", \"channel\": 0, \"number\": 0}, \"outputs\": [], " + RECT + "}";
        assertEquals("", problems(template(master.formatted("m") + ", " + fader.formatted("m"))));
        assertEquals("", problems(template(master.formatted("normal") + ", " + fader.formatted("normal"))));
        assertTrue(problems(template(master.formatted("nope"))).contains("nope"));
        assertTrue(problems(template(fader.formatted("nope"))).contains("nope"));
        assertTrue(problems(template(fader.replace("\"worksIn\"", "\"switchesTo\"").formatted("normal"))).contains("only a button"));
    }

    @Test
    void aMeterHasTwoToThirtyTwoSegments() {
        var meter = "{\"id\": \"m\", \"kind\": \"meter\", \"segments\": %d, \"outputs\": [{\"recipe\": \"mackieMeter\", \"number\": 0}], " + RECT + "}";
        assertEquals("", problems(template(meter.formatted(8))));
        assertTrue(problems(template(meter.formatted(1))).contains("segment"));
        assertTrue(problems(template(meter.formatted(33))).contains("segment"));
        assertTrue(problems(template("{\"id\": \"b\", \"kind\": \"button\", \"segments\": 8, \"outputs\": [], " + RECT + "}")).contains("segment"));
    }

    @Test
    void aMeterFollowsAControlOfTheTemplate() {
        var meter = "{\"id\": \"m\", \"kind\": \"meter\", \"follows\": \"%s\", \"outputs\": [{\"recipe\": \"mackieMeter\", \"number\": 0}], " + RECT + "}";
        var fader = "{\"id\": \"f\", \"kind\": \"fader\", \"input\": {\"type\": \"pitchBend\", \"channel\": 0, \"number\": 0}, \"outputs\": [], " + RECT + "}";
        assertEquals("", problems(template(fader + ", " + meter.formatted("f"))));
        assertTrue(problems(template(fader + ", " + meter.formatted("nope"))).contains("nope"));
        assertTrue(problems(template(fader.replace("\"outputs\": []", "\"follows\": \"f\", \"outputs\": []"))).contains("follows"));
    }

    @Test
    void aMackieMeterIsOnAMeter() {
        assertTrue(problems(template("{\"id\": \"b\", \"kind\": \"button\", \"input\": {\"type\": \"note\", \"channel\": 0, \"number\": 1}, "
                + "\"outputs\": [{\"recipe\": \"mackieMeter\", \"number\": 0}], " + RECT + "}")).contains("mackieMeter"));
    }

    @Test
    void onlyAKnobIsPressedThroughItsPush() {
        var result = problems(template("{\"id\": \"b\", \"kind\": \"button\", \"input\": {\"type\": \"note\", \"channel\": 0, \"number\": 1}, "
                + "\"push\": {\"type\": \"note\", \"channel\": 0, \"number\": 2}, \"outputs\": [], " + RECT + "}"));

        assertTrue(result.contains("'b'") || result.contains("b "), result);
    }

    @Test
    void aPushCannotListenToAnotherControlsMessage() {
        var result = problems(template("""
                {"id": "k", "kind": "encoder", "input": {"type": "cc", "channel": 0, "number": 16, "encoding": "signMagnitude"},
                 "push": {"type": "note", "channel": 0, "number": 5}, "outputs": [], %1$s},
                {"id": "b", "kind": "button", "input": {"type": "note", "channel": 0, "number": 5}, "outputs": [], %1$s}""".formatted(RECT)));

        assertTrue(result.contains("'b'") && result.contains("'k'"), result);
    }

    @Test
    void anIconIsAShortName() {
        var result = problems(template("{\"id\": \"p\", \"kind\": \"button\", \"icon\": \"<svg onload=x>\", \"outputs\": [], " + RECT + "}"));

        assertTrue(result.contains("icon"), result);
    }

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

    @Test
    void aTimeFormatHasHoursAndMinutes() {
        var display = "{\"id\": \"d\", \"kind\": \"segmentDisplay\", \"outputs\": [{\"recipe\": \"mackieTimecode\", \"timeFormat\": \"%s\"}], " + RECT + "}";
        assertTrue(problems(template(display.formatted("HHmmss   "))).isEmpty());
        assertTrue(problems(template(display.formatted("HH:mm"))).isEmpty());
        assertFalse(problems(template(display.formatted("hh:mm"))).isEmpty());
        assertFalse(problems(template(display.formatted("ss"))).isEmpty());
    }
}
