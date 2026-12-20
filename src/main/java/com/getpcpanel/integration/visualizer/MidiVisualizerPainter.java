package com.getpcpanel.integration.visualizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.getpcpanel.device.feedback.FeedbackOutputs.Kind;
import com.getpcpanel.device.feedback.FeedbackOutputs.Output;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;
import com.getpcpanel.integration.visualizer.VisualizerPainter.Music;

/**
 * Turns one frame of the music into what a MIDI device's outputs show. Pure: everything it needs comes in as arguments.
 *
 * <p>Lights are taken in rows, as they sit in the drawing (by their bottom edge). A row of {@link #MIN_BAR} or more is a
 * bar graph of one band, filling from the left: the bottom row the bass, rows further up the higher bands. Lights in
 * shorter rows flash on the beat. One LED ring shows the bass, several take the bands in turn; one meter shows the whole
 * mix, several the bands from left to right.
 */
final class MidiVisualizerPainter {
    /** The fewest lights in a row that make a bar graph. */
    static final int MIN_BAR = 3;
    /** How much of a beat flash is left while the short rows are still lit. */
    static final float FLASH = 0.5f;

    /** One frame: a level (0–255) per level output and meter, a state per light, by output index. */
    record Frame(Map<Integer, Integer> levels, Map<Integer, LightState> lights) {
    }

    private MidiVisualizerPainter() {
    }

    /** A frame for {@code outputs}: every one of them is in it, dark or at 0 when quiet. */
    static Frame paint(List<Output> outputs, Music music) {
        var levels = new HashMap<Integer, Integer>();
        var lights = new HashMap<Integer, LightState>();

        var rows = rows(outputs.stream().filter(o -> o.kind() == Kind.light).toList());
        var bars = rows.stream().filter(r -> r.size() >= MIN_BAR).toList();
        for (var row : rows) {
            var bar = bars.indexOf(row);
            if (bar < 0) {
                var state = music.glow() > FLASH ? LightState.on : LightState.off;
                row.forEach(o -> lights.put(o.index(), state));
                continue;
            }
            var fromBottom = bars.size() - 1 - bar;
            var level = music.bands()[Math.min(BandAnalyzer.BANDS - 1, fromBottom * BandAnalyzer.BANDS / bars.size())];
            var lit = Math.round(Math.clamp(level, 0f, 1f) * row.size());
            for (var i = 0; i < row.size(); i++) {
                lights.put(row.get(i).index(), i < lit ? LightState.on : LightState.off);
            }
        }

        var rings = readingOrder(outputs.stream().filter(o -> o.kind() == Kind.level).toList());
        for (var i = 0; i < rings.size(); i++) {
            levels.put(rings.get(i).index(), level(music.bands()[i % BandAnalyzer.BANDS]));
        }

        var meters = outputs.stream().filter(o -> o.kind() == Kind.meter).sorted(Comparator.comparingDouble(o -> x(o.rect()))).toList();
        for (var i = 0; i < meters.size(); i++) {
            levels.put(meters.get(i).index(), level(meters.size() == 1 ? music.overall() : music.bands()[i % BandAnalyzer.BANDS]));
        }
        return new Frame(levels, lights);
    }

    /**
     * The outputs in rows, top to bottom, each left to right. An output joins a row when its bottom edge is within half
     * the height of the row's shortest control (or its own, if shorter), so a tall control and small buttons beside it
     * share a row. One without a place is a row of its own, at the end.
     */
    static List<List<Output>> rows(List<Output> outputs) {
        var placed = outputs.stream().filter(o -> o.rect() != null).sorted(Comparator.comparingDouble(o -> bottom(o.rect()))).toList();
        var rows = new ArrayList<List<Output>>();
        var rowBottom = 0.0;
        var rowShortest = 0.0;
        List<Output> current = null;
        for (var o : placed) {
            var rect = o.rect();
            if (current != null && Math.abs(bottom(rect) - rowBottom) <= Math.min(rowShortest, rect.h()) / 2) {
                current.add(o);
                rowShortest = Math.min(rowShortest, rect.h());
                continue;
            }
            current = new ArrayList<>();
            current.add(o);
            rows.add(current);
            rowBottom = bottom(rect);
            rowShortest = rect.h();
        }
        rows.forEach(row -> row.sort(Comparator.comparingDouble(o -> o.rect().x())));
        outputs.stream().filter(o -> o.rect() == null).forEach(o -> rows.add(new ArrayList<>(List.of(o))));
        return rows;
    }

    private static List<Output> readingOrder(List<Output> outputs) {
        return rows(outputs).stream().flatMap(List::stream).toList();
    }

    private static int level(float value) {
        return Math.round(Math.clamp(value, 0f, 1f) * 255);
    }

    private static double bottom(Rect rect) {
        return rect.y() + rect.h();
    }

    private static double x(Rect rect) {
        return rect == null ? Double.MAX_VALUE : rect.x();
    }
}
