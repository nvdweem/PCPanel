package com.getpcpanel.integration.visualizer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.feedback.FeedbackOutputs.Kind;
import com.getpcpanel.device.feedback.FeedbackOutputs.Output;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;
import com.getpcpanel.integration.visualizer.VisualizerPainter.Music;

class MidiVisualizerPainterTest {
    private int next;

    private Output light(double x, double y, double w, double h) {
        var i = next++;
        return new Output(i, "l" + i, ControlKind.button, Kind.light, 0, new Rect(x, y, w, h, null), true);
    }

    private Output ring(double x, double y) {
        var i = next++;
        return new Output(i, "r" + i, ControlKind.encoder, Kind.level, 0, new Rect(x, y, 4, 4, null), true);
    }

    private Output meter(double x) {
        var i = next++;
        return new Output(i, "m" + i, ControlKind.meter, Kind.meter, 0, new Rect(x, 10, 1, 10, null), true);
    }

    /** A row of {@code n} buttons whose bottom edge is at {@code bottom}. */
    private List<Output> row(int n, double bottom) {
        var out = new ArrayList<Output>();
        for (var i = 0; i < n; i++) {
            out.add(light(10 + 6 * i, bottom - 4, 5, 4));
        }
        return out;
    }

    private static Music music(float bass, float lowMids, float highMids, float treble, float overall, float glow) {
        return new Music(new float[] { bass, lowMids, highMids, treble }, overall, glow);
    }

    private static String lit(List<Output> row, Map<Integer, LightState> lights) {
        var sb = new StringBuilder();
        for (var o : row) {
            sb.append(lights.get(o.index()) == LightState.on ? '#' : '.');
        }
        return sb.toString();
    }

    @Test
    void eachRowOfLightsFillsFromTheLeftWithABandBassAtTheBottom() {
        var top = row(4, 20);
        var middle = row(4, 30);
        var bottom = row(4, 40);
        var all = new ArrayList<Output>();
        all.addAll(top);
        all.addAll(bottom); // the order outputs come in doesn't decide their place
        all.addAll(middle);

        var frame = MidiVisualizerPainter.paint(all, music(1f, 0.5f, 0f, 0f, 0.5f, 0));

        assertEquals("####", lit(bottom, frame.lights()));
        assertEquals("##..", lit(middle, frame.lights()));
        assertEquals("....", lit(top, frame.lights()));
    }

    @Test
    void aRowReadsLeftToRight() {
        var row = new ArrayList<>(row(4, 30));
        var reversed = new ArrayList<>(row).reversed();

        var frame = MidiVisualizerPainter.paint(reversed, music(0.25f, 0, 0, 0, 0, 0));

        assertEquals("#...", lit(row, frame.lights()));
    }

    @Test
    void lightsOfDifferentHeightsShareARowByTheirBottomEdge() {
        var tall = light(10, 10, 5, 20); // bottom 30
        var small = light(16, 27, 5, 3); // bottom 30
        var smallToo = light(22, 26, 5, 3.5); // bottom 29.5
        var below = light(28, 34, 5, 3); // bottom 37, a row of its own

        var rows = MidiVisualizerPainter.rows(List.of(below, smallToo, tall, small));

        assertEquals(List.of(List.of(tall, small, smallToo), List.of(below)), rows);
    }

    @Test
    void lightsInRowsTooShortForABarFlashOnTheBeat() {
        var bar = row(3, 40);
        var pair = row(2, 20);
        var lone = light(50, 50, 5, 4);
        var all = new ArrayList<Output>(bar);
        all.addAll(pair);
        all.add(lone);

        var beat = MidiVisualizerPainter.paint(all, music(0, 0, 0, 0, 0.5f, 1f));
        var after = MidiVisualizerPainter.paint(all, music(0, 0, 0, 0, 0.5f, 0.3f));

        assertEquals("##", lit(pair, beat.lights()));
        assertEquals(LightState.on, beat.lights().get(lone.index()));
        assertEquals("...", lit(bar, beat.lights()));
        assertEquals("..", lit(pair, after.lights()));
        assertEquals(LightState.off, after.lights().get(lone.index()));
    }

    @Test
    void oneRingShowsTheBassAndSeveralTakeTheBandsInTurn() {
        var only = ring(10, 10);
        assertEquals(Map.of(only.index(), 255), MidiVisualizerPainter.paint(List.of(only), music(1f, 0.5f, 0, 0, 0, 0)).levels());

        var a = ring(10, 10);
        var b = ring(20, 10);
        var c = ring(30, 10);
        var levels = MidiVisualizerPainter.paint(List.of(c, a, b), music(1f, 0.5f, 0, 0, 0, 0)).levels();
        assertEquals(Map.of(a.index(), 255, b.index(), 128, c.index(), 0), levels);
    }

    @Test
    void oneMeterShowsTheWholeMixAndSeveralTakeTheBands() {
        var only = meter(10);
        assertEquals(Map.of(only.index(), 128), MidiVisualizerPainter.paint(List.of(only), music(1f, 0, 0, 0, 0.5f, 0)).levels());

        var left = meter(10);
        var right = meter(12);
        var levels = MidiVisualizerPainter.paint(List.of(right, left), music(1f, 0.5f, 0, 0, 0.2f, 0)).levels();
        assertEquals(Map.of(left.index(), 255, right.index(), 128), levels);
    }

    @Test
    void everyOutputItIsGivenIsInTheFrameEvenWhenQuiet() {
        var outputs = new ArrayList<Output>(row(3, 30));
        outputs.add(ring(50, 10));
        outputs.add(meter(60));

        var frame = MidiVisualizerPainter.paint(outputs, Music.QUIET);

        assertEquals(3, frame.lights().size());
        assertEquals(2, frame.levels().size());
        frame.lights().values().forEach(state -> assertEquals(LightState.off, state));
        frame.levels().values().forEach(level -> assertEquals(0, level));
    }
}
