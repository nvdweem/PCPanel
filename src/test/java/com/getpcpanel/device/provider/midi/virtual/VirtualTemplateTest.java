package com.getpcpanel.device.provider.midi.virtual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;

class VirtualTemplateTest {
    private static MidiTemplate run(String controls) {
        return VirtualTemplate.of(MidiTemplate.read("""
                {"formatVersion": 1, "id": "t", "name": "T", "layout": {"width": 100, "height": 100}, "controls": [%s]}""".formatted(controls)));
    }

    private static String bare(String kind, double w, double h) {
        return "{\"id\": \"" + kind + "\", \"kind\": \"" + kind + "\", \"outputs\": [], \"rect\": {\"x\": 0, \"y\": 0, \"w\": " + w + ", \"h\": " + h + "}}";
    }

    @Test
    void aControlWithoutMessagesWorksByItsKind() {
        for (var kind : new String[] { "fader", "knob", "encoder", "wheel" }) {
            var t = run(bare(kind, 10, 10));
            assertTrue(MidiTemplateCodec.showsLevel(t.controls().getFirst()), kind);
            var layout = TemplateDescriptorFactory.build("midi", "T", t, new LinkedHashMap<>()).layout();
            assertFalse(layout.items().getFirst().silent(), kind);
        }
        for (var kind : new String[] { "button", "pad", "led" }) {
            assertTrue(MidiTemplateCodec.showsLight(run(bare(kind, 10, 10)).controls().getFirst()), kind);
        }
        assertTrue(MidiTemplateCodec.showsMeter(run(bare("meter", 2, 20)).controls().getFirst()));
    }

    @Test
    void aDisplayWithoutASizeOfItsOwnHasTwoLinesThatFit() {
        var display = run(bare("display", 24, 6)).controls().getFirst();

        assertEquals(2, MidiTemplateCodec.textLines(display));
        assertEquals(13, MidiTemplateCodec.textColumns(display));
        var wide = run(bare("display", 100, 2)).controls().getFirst();
        assertEquals(40, MidiTemplateCodec.textColumns(wide));
    }

    @Test
    void aSegmentDisplayShowsAWholeTimeWithItsColons() {
        var t = run(bare("segmentDisplay", 24, 6));

        assertEquals(8, MidiTemplateCodec.textWidth(t.controls().getFirst()));
        var digits = new MidiTemplateCodec(t).shownText("segmentDisplay", "12:34:56").digits();
        assertEquals(8, digits.size());
        assertTrue((digits.get(2) & 0x100) != 0, "a colon between hours and minutes");
        assertEquals(3, MidiTemplateCodec.textWidth(run(bare("segmentDisplay", 10, 5.5)).controls().getFirst()));
    }

    @Test
    void aDisplayKeepsTheSizeItsTemplateGivesIt() {
        var t = run("{\"id\": \"d\", \"kind\": \"display\", \"outputs\": [{\"recipe\": \"mackieScribble\", \"line\": 0}], \"rect\": {\"x\": 0, \"y\": 0, \"w\": 20, \"h\": 5}}");

        assertEquals(1, MidiTemplateCodec.textLines(t.controls().getFirst()));
        assertEquals(7, MidiTemplateCodec.textColumns(t.controls().getFirst()));
    }

    @Test
    void everyBuiltInTemplateRunsWithoutASilentControl() {
        var registry = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates", java.nio.file.Path.of("target", "no-user-templates"));
        for (var info : registry.infos()) {
            var t = VirtualTemplate.of(registry.find(info.id()).orElseThrow());
            var layout = TemplateDescriptorFactory.build("midi", "T", t, new LinkedHashMap<>()).layout();
            assertTrue(layout.items().stream().noneMatch(i -> i.silent()), info.id());
        }
    }
}
