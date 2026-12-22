package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;

class TemplateLearningTest {
    private static LearnedSource source(int status, int number, int value) {
        var message = new MidiMessage(status, number, value);
        var source = new LearnedSource(LearnedSource.keyOf(message).orElseThrow());
        source.add(message);
        return source;
    }

    @Test
    void learnedControlsSitFourInARowAndTheCanvasGrowsWhenItIsFull() {
        var template = TemplateLearning.empty("nanoKONTROL");
        for (var cc = 1; cc <= 9; cc++) {
            template = TemplateLearning.add(template, source(0xB0, cc, 64));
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
            template = TemplateLearning.add(template, source(0x90, note, 127));
        }

        assertEquals(TemplateLearning.HEIGHT, template.layout().height());
        assertEquals("Note 8", template.controls().getLast().label());
    }

    @Test
    void aSpotTakenByHandIsSkipped() {
        var template = TemplateLearning.add(TemplateLearning.empty("x"), source(0xB0, 1, 64));
        template = TemplateLearning.add(template, source(0xB1, 2, 64));

        assertEquals("CC 2 ch 2", template.controls().get(1).label());
        assertTrue(template.controls().get(1).rect().x() > template.controls().get(0).rect().x());
    }
}
