package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType;

class TemplateLearningTest {
    /** {@code template} with a knob for a CC ({@code 0xB0}…) or a button for a note ({@code 0x90}…), named as the device sends it. */
    private static MidiTemplate add(MidiTemplate template, int status, int number) {
        var cc = (status & 0xF0) == 0xB0;
        var binding = new InputBinding(cc ? InputType.cc : InputType.note, status & 0x0F, number, null, null, null);
        return TemplateLearning.add(template, cc ? ControlKind.knob : ControlKind.button, binding, TemplateLearning.label(binding));
    }

    @Test
    void addedControlsSitFourInARowAndTheCanvasGrowsWhenItIsFull() {
        var template = TemplateLearning.empty("nanoKONTROL");
        for (var cc = 1; cc <= 9; cc++) {
            template = add(template, 0xB0, cc);
        }

        var first = template.controls().getFirst().rect();
        var fifth = template.controls().get(4).rect();
        assertEquals(first.x(), fifth.x(), "the fifth starts the second row");
        assertTrue(fifth.y() > first.y());
        assertEquals(200, template.layout().width());
        assertTrue(template.layout().height() > TemplateLearning.HEIGHT, "a third row makes the canvas taller");
        assertTrue(MidiTemplateValidator.problems(template).isEmpty(), MidiTemplateValidator.problems(template).toString());
    }

    @Test
    void twoRowsFitTheFirstCanvas() {
        var template = TemplateLearning.empty("nanoKONTROL");
        for (var note = 1; note <= 8; note++) {
            template = add(template, 0x90, note);
        }

        assertEquals(TemplateLearning.HEIGHT, template.layout().height());
        assertEquals("Note 8", template.controls().getLast().label());
    }

    @Test
    void aSpotTakenByHandIsSkipped() {
        var template = add(TemplateLearning.empty("x"), 0xB0, 1);
        template = add(template, 0xB1, 2);

        assertEquals("CC 2 ch 2", template.controls().get(1).label());
        assertTrue(template.controls().get(1).rect().x() > template.controls().get(0).rect().x());
    }
}
