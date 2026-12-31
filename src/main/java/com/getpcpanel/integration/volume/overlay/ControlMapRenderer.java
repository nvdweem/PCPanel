package com.getpcpanel.integration.volume.overlay;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.integration.volume.overlay.ControlMap.Control;
import com.getpcpanel.integration.volume.overlay.ControlMap.Kind;
import com.getpcpanel.integration.volume.overlay.ControlMap.State;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.Canvas;
import com.getpcpanel.util.image.SystemCanvas;

import one.util.streamex.StreamEx;

/**
 * Draws a {@link ControlMap} in the overlay's colors and font. A PCPanel is drawn to its own measures, with a line from
 * each control to what it does. One drawn from a template has too many controls for that: its picture has their names on
 * them, those that do something lit up, and a list beside it (or below a wide one) tells by the same names what.
 *
 * <p>Sizes are in units at zoom 1. The same drawing on a canvas of one pixel tells how large it becomes, since that
 * depends on how the texts wrap.
 */
final class ControlMapRenderer {
    /** How much of the free part of the screen it takes at most. */
    private static final float MOST = 0.92f;
    /** The height of a screen on which it is drawn at zoom 1; on a taller one it grows along. */
    private static final float USUAL_HEIGHT = 1080;

    private static final int PAD = 28;
    private static final int TITLE = 20;
    private static final int NAME = 17;
    private static final int MAIN = 14;
    private static final int SMALL = 13;
    /** Between a line's end and the text it leads to. */
    private static final int LEAD = 8;

    // A PCPanel Pro, in units of its own as it is measured from the top left of its front.
    private static final float PRO = 1.18f;
    private static final float PRO_WIDTH = 438.5f;
    private static final float PRO_HEIGHT = 579;
    private static final float[][] PRO_KNOBS = { { 152.8f, 83.8f }, { 285.8f, 83.8f }, { 86.3f, 181.3f }, { 219.3f, 181.3f }, { 352.3f, 181.3f } };
    private static final float[] PRO_SLIDERS = { 80.3f, 173, 265.7f, 358.4f };
    private static final float PRO_SLIDER_TOP = 290;
    private static final float PRO_SLIDER_HEIGHT = 255;
    private static final float KNOB = 82;
    /** What a knob beside the device's edge does, next to the device. */
    private static final int TEXT_WIDTH = 235;
    private static final int GUTTER = 26;

    // A PCPanel Mini or RGB, likewise.
    private static final float MINI = 1.4f;
    private static final float MINI_WIDTH = 521;
    private static final float MINI_HEIGHT = 210;
    private static final float[] MINI_KNOBS = { 88, 203, 318, 433 };
    private static final float MINI_KNOB_Y = 116;

    private static final int LIST_WIDTH = 360;
    private static final int TAG_WIDTH = 52;
    private static final int COLUMN_GAP = 26;
    private static final int ROW_GAP = 9;

    private static final int CHASSIS = 0xFF0F1115;
    private static final int RAISED = 0xFF1E2128;
    private static final int LINE = 0xFF343944;
    private static final int ACTIVE = 0xFF353B47;
    private static final int UNLIT = 0xFF3A3F4A;
    /** The line and ring of a control that does something while its light is off. */
    private static final int DIM = 0xFF8A919D;
    private static final int FAINT = 0xFF6B717D;

    private record Size(float width, float height) {
    }

    private final ControlMap map;
    private final Canvas g;
    private final float zoom;
    private final String font;
    private final int background;
    private final int text;
    private final int muted;
    private final int accent;
    private final int corner;
    /** How wide the names in the list are. */
    private float names;

    private ControlMapRenderer(ControlMap map, Save save, Canvas canvas, float zoom) {
        this.map = map;
        g = canvas;
        this.zoom = zoom;
        font = StringUtils.defaultIfBlank(save.getOverlayFontFamily(), "Segoe UI");
        // Much to read, so hardly see-through whatever is set for the overlay's bar.
        var chosen = OverlayRenderer.parseColor(save.getOverlayBackgroundColor(), 0xFF15171C);
        background = Math.max(chosen >>> 24, 0xF0) << 24 | chosen & 0xFFFFFF;
        text = OverlayRenderer.parseColor(save.getOverlayTextColor(), 0xFFE9EBF0);
        muted = faded(text, 0.62f);
        accent = OverlayRenderer.parseColor(save.getOverlayBarColor(), 0xFFFFB020) | 0xFF000000;
        corner = Math.clamp(save.getOverlayWindowCornerRounding(), 0, 40);
    }

    /** The picture for a free part of the screen of {@code roomWidth} by {@code roomHeight} units, with {@code scale} pixels to each. */
    static Canvas draw(ControlMap map, Save save, float scale, int roomWidth, int roomHeight) {
        var zoom = Math.max(1, roomHeight / USUAL_HEIGHT);
        var size = measure(map, save, zoom);
        for (var i = 0; i < 5; i++) { // texts wrap differently at another zoom, so once is not always enough
            var fits = Math.min(MOST * roomWidth / size.width, MOST * roomHeight / size.height);
            if (fits >= 1) {
                break;
            }
            zoom *= fits;
            size = measure(map, save, zoom);
        }
        var canvas = SystemCanvas.create((int) Math.ceil(size.width), (int) Math.ceil(size.height), scale);
        try {
            new ControlMapRenderer(map, save, canvas, zoom).draw(size);
            return canvas;
        } catch (RuntimeException | Error e) {
            canvas.close();
            throw e;
        }
    }

    private static Size measure(ControlMap map, Save save, float zoom) {
        try (var probe = SystemCanvas.create(1, 1)) {
            return new ControlMapRenderer(map, save, probe, zoom).draw(new Size(0, 0));
        }
    }

    private float z(float units) {
        return units * zoom;
    }

    private Size draw(Size size) {
        g.fillRoundRect(0, 0, size.width, size.height, z(corner), background);
        var top = z(PAD + TITLE + 28);
        var body = map.layout() == null ? device(z(PAD), top) : picture(map.layout(), z(PAD), top);
        header(z(PAD), body.width);
        return new Size(body.width + 2 * z(PAD), top + body.height + z(PAD));
    }

    private void header(float x, float width) {
        setFont(true, TITLE);
        var baseline = z(PAD) + g.ascent();
        var title = cut(map.title(), width * (map.layout() == null ? 0.3f : 0.6f));
        string(title, x, baseline, text);
        var used = g.stringWidth(title) + z(24);
        setFont(false, MAIN);
        var subtitle = cut(map.subtitle(), map.layout() == null ? width * 0.3f : width - used);
        string(subtitle, x + width - g.stringWidth(subtitle), baseline, muted);
    }

    // ── a few large controls ─────────────────────────────────────────────────

    /** The device with its measures, and each control's actions where its line leads. */
    private Size device(float left, float top) {
        var rows = map.rows();
        if (rows.stream().map(List::size).toList().equals(List.of(2, 3, 4))) {
            return pro(left, top);
        }
        return row(rows.stream().flatMap(List::stream).toList(), left, top);
    }

    /**
     * A PCPanel Pro. The outer knobs have their actions beside them; the middle one's line goes up between the top two,
     * and the sliders' go down.
     */
    private Size pro(float left, float top) {
        var u = z(PRO);
        var knobs = StreamEx.of(map.rows().get(0)).append(map.rows().get(1)).toList();
        var sliders = map.rows().get(2);
        var side = z(TEXT_WIDTH + GUTTER);
        var x = left + side;
        var middle = knobs.get(3);
        var above = middle.lines().isEmpty() ? 0 : texts(middle, 0, 0, Side.MIDDLE, z(TEXT_WIDTH + 60), false) + z(LEAD + 10);
        // beside the title there is room for it
        var y = Math.max(top, z(PAD) + above);
        var width = PRO_WIDTH * u;
        var height = PRO_HEIGHT * u;
        chassis(x, y, width, height, 34 * u);

        if (!middle.lines().isEmpty()) {
            var at = x + PRO_KNOBS[3][0] * u;
            line(at, y + (PRO_KNOBS[3][1] - KNOB / 2 - 4) * u, at, y - z(10), lightOf(middle));
            texts(middle, at - z(TEXT_WIDTH + 60) / 2, y - above, Side.MIDDLE, z(TEXT_WIDTH + 60), true);
        }
        beside(knobs.get(0), PRO_KNOBS[0], knobs.get(2), PRO_KNOBS[2], x, y, u, true);
        beside(knobs.get(1), PRO_KNOBS[1], knobs.get(4), PRO_KNOBS[4], x, y, u, false);
        for (var i = 0; i < knobs.size(); i++) {
            knob(knobs.get(i), x + PRO_KNOBS[i][0] * u, y + PRO_KNOBS[i][1] * u, KNOB * u);
        }
        var below = 0f;
        var column = (PRO_SLIDERS[1] - PRO_SLIDERS[0]) * u;
        for (var i = 0; i < sliders.size(); i++) {
            var slider = sliders.get(i);
            var at = x + PRO_SLIDERS[i] * u;
            if (!slider.lines().isEmpty()) {
                line(at, y + (PRO_SLIDER_TOP + PRO_SLIDER_HEIGHT + 6) * u, at, y + height + z(10), lightOf(slider));
                below = Math.max(below, texts(slider, at - column / 2 + z(2), y + height + z(10 + LEAD), Side.MIDDLE, column - z(4), true));
            }
            slider(slider, at, y + PRO_SLIDER_TOP * u, PRO_SLIDER_HEIGHT * u, u, i < 2 ? -1 : 1, "S" + (i + 1));
        }
        var end = y + height + (below == 0 ? 0 : z(10 + LEAD) + below);
        if (map.logo() != null) {
            var color = OverlayRenderer.parseColor(map.logo().color());
            setFont(true, 17);
            centered("PC", x + width / 2, y + 520 * u, z(50), color == null ? FAINT : color | 0xFF000000);
            setFont(true, 9);
            centered("Panel", x + width / 2, y + 533 * u, z(50), color == null ? FAINT : color | 0xFF000000);
            if (map.logo().state() != null) {
                setFont(false, SMALL);
                var says = map.logo().state();
                var shown = cut("Logo: " + says.text(), width);
                end += z(12);
                state(new State(shown, says.color()), x + (width - g.stringWidth(shown) - z(14)) / 2, end);
                end += g.ascent() + g.descent();
            }
        }
        return new Size(width + 2 * side, end - top);
    }

    /** Two knobs above each other with their actions at one side of the device, the upper ones moved up where they need the room. */
    private void beside(Control upper, float[] upperAt, Control lower, float[] lowerAt, float x, float y, float u, boolean left) {
        setFont(true, NAME);
        var firstLine = (g.ascent() + g.descent()) / 2f;
        var width = z(TEXT_WIDTH);
        var edge = left ? x - z(GUTTER) : x + PRO_WIDTH * u + z(GUTTER);
        var lowerTop = y + lowerAt[1] * u - firstLine;
        var upperTop = y + upperAt[1] * u - firstLine;
        if (!lower.lines().isEmpty()) {
            upperTop = Math.min(upperTop, lowerTop - z(12) - texts(upper, 0, 0, Side.LEFT, width, false));
        }
        for (var i = 0; i < 2; i++) {
            var control = i == 0 ? upper : lower;
            var at = i == 0 ? upperAt : lowerAt;
            if (!control.lines().isEmpty()) {
                var from = x + (at[0] + (left ? -1 : 1) * (KNOB / 2 + 4)) * u;
                line(from, y + at[1] * u, edge, y + at[1] * u, lightOf(control));
                texts(control, left ? edge - z(LEAD) - width : edge + z(LEAD), i == 0 ? upperTop : lowerTop, left ? Side.RIGHT : Side.LEFT, width, true);
            }
        }
    }

    /** Controls next to each other, a PCPanel Mini's where they are on it, with their actions below. */
    private Size row(List<Control> row, float left, float top) {
        var mini = row.size() == MINI_KNOBS.length && row.stream().allMatch(c -> c.kind() == Kind.KNOB);
        var u = z(MINI);
        var sliders = row.stream().anyMatch(c -> c.kind() == Kind.SLIDER);
        var column = mini ? (MINI_KNOBS[1] - MINI_KNOBS[0]) * u : z(Math.clamp(1200 / Math.max(1, row.size()), 76, 160));
        var width = mini ? MINI_WIDTH * u : Math.max(z(440), column * row.size() + z(30));
        var height = mini ? MINI_HEIGHT * u : z(sliders ? 300 : 170);
        chassis(left, top, width, height, z(34));
        var highest = 0f;
        for (var i = 0; i < row.size(); i++) {
            var control = row.get(i);
            var x = mini ? left + MINI_KNOBS[i] * u : left + width / 2 + column * (i - (row.size() - 1) / 2f);
            var y = top + (mini ? MINI_KNOB_Y * u : height / 2);
            var half = switch (control.kind()) {
                case KNOB -> KNOB / 2 * (mini ? u : z(1)) + z(5);
                case SLIDER -> z(113);
                case BUTTON -> z(37);
            };
            if (!control.lines().isEmpty()) {
                line(x, y + half, x, top + height + z(10), lightOf(control));
                highest = Math.max(highest, texts(control, x - column / 2 + z(5), top + height + z(10 + LEAD), Side.MIDDLE, column - z(10), true));
            }
            switch (control.kind()) {
                case KNOB -> knob(control, x, y, KNOB * (mini ? u : z(1)));
                case SLIDER -> slider(control, x, y - z(107), z(214), z(1), 0, "");
                case BUTTON -> button(control, x, y);
            }
        }
        return new Size(width, height + (highest == 0 ? 0 : z(10 + LEAD) + highest));
    }

    private enum Side {
        LEFT, MIDDLE, RIGHT
    }

    /** What a control does: its name large, under it why its light has its color and how else it is used. How high that is. */
    private float texts(Control control, float x, float y, Side side, float width, boolean paint) {
        var at = y;
        var first = true;
        for (var line : control.lines()) {
            var how = line.how().isBlank() ? "" : line.how() + "  ";
            var picture = first && control.icon() != null ? z(NAME + 8) : 0;
            setFont(first, first ? nameSize(line.text(), width) : MAIN);
            var height = g.ascent() + g.descent();
            var before = picture + g.stringWidth(how);
            var parts = first ? wrap(line.text(), width - before, 3) : List.of(cut(line.text(), width - before));
            for (var i = 0; i < parts.size(); i++) {
                if (paint) {
                    var lead = i == 0 || side == Side.LEFT ? before : 0;
                    var start = x + from(side, width - lead - g.stringWidth(parts.get(i)));
                    if (i == 0) {
                        if (picture > 0) {
                            var size = Math.round(z(NAME + 3));
                            g.drawImage(control.icon(), Math.round(start), Math.round(at + (height - size) / 2f), size, size);
                        }
                        string(how, start + picture, at + g.ascent(), faded(text, 0.5f));
                    }
                    string(parts.get(i), start + lead, at + g.ascent(), first ? text : faded(text, 0.75f));
                }
                at += height;
            }
            at += z(1);
            if (first && control.state() != null) {
                setFont(false, SMALL - 1);
                var shown = cut(control.state().text(), width - z(14));
                if (paint) {
                    state(new State(shown, control.state().color()), x + from(side, width - g.stringWidth(shown) - z(14)), at);
                }
                at += g.ascent() + g.descent() + z(1);
            }
            first = false;
        }
        return at - y;
    }

    /** As large as leaves its longest word whole. */
    private int nameSize(String name, float width) {
        for (var size = NAME; size > SMALL; size--) {
            setFont(true, size);
            if (StreamEx.of(name.split(" ")).allMatch(word -> g.stringWidth(word) <= width)) {
                return size;
            }
        }
        return SMALL;
    }

    private static float from(Side side, float room) {
        return switch (side) {
            case LEFT -> 0;
            case MIDDLE -> room / 2;
            case RIGHT -> room;
        };
    }

    /** A dot in the light's color, and why it has that. The font is set already. */
    private void state(State state, float x, float y) {
        var color = OverlayRenderer.parseColor(state.color());
        var middle = y + (g.ascent() + g.descent()) / 2f;
        circle(x + z(4.5f), middle, z(9), color == null ? muted : color | 0xFF000000);
        string(state.text(), x + z(14), y + g.ascent(), text);
    }

    private int lightOf(Control control) {
        if (control.lines().isEmpty()) {
            return UNLIT;
        }
        var color = OverlayRenderer.parseColor(control.color());
        var bright = color != null && Math.max(color >> 16 & 0xFF, Math.max(color >> 8 & 0xFF, color & 0xFF)) > 40;
        return bright ? color | 0xFF000000 : DIM;
    }

    private void chassis(float x, float y, float width, float height, float corner) {
        g.fillRoundRect(x - z(2), y - z(2), width + z(4), height + z(4), 2 * corner + z(4), 0xFF5D6269);
        g.fillRoundRect(x, y, width, height, 2 * corner, x, y, 0xFF1B1D22, x, y + height, 0xFF101114);
    }

    private void knob(Control control, float middleX, float middleY, float size) {
        var used = !control.lines().isEmpty();
        var light = lightOf(control);
        if (used && light != DIM) {
            for (var glow = 4; glow > 0; glow--) {
                circle(middleX, middleY, size + z(glow * 4), faded(light, 0.05f));
            }
        }
        circle(middleX, middleY, size, light);
        circle(middleX, middleY, size * 0.9f, 0xFF0E1014);
        var cap = size * 0.76f;
        circle(middleX, middleY, cap + z(2), 0xFF050608);
        disc(middleX, middleY, cap, used ? 0xFF4A515D : 0xFF2C313A, used ? 0xFF1C1F26 : 0xFF15181D);
        disc(middleX, middleY, cap * 0.88f, used ? 0xFF343A44 : 0xFF23272F, used ? 0xFF22262E : 0xFF181B21);
        if (control.level() >= 0) {
            var angle = Math.toRadians(-135 + control.level() * 270.0);
            var x = (float) Math.sin(angle);
            var y = -(float) Math.cos(angle);
            line(middleX + x * cap * 0.24f, middleY + y * cap * 0.24f, middleX + x * cap * 0.42f, middleY + y * cap * 0.42f, z(4), used ? 0xFFF2F4F8 : FAINT);
        }
    }

    /**
     * A slider in its slot. A PCPanel Pro has the light beside it, in five pieces that get narrower towards the bottom,
     * under a lit name: on its left ({@code light} -1) or its right (1). Any other has none (0).
     */
    private void slider(Control control, float middleX, float top, float height, float u, int light, String name) {
        var used = !control.lines().isEmpty();
        var color = lightOf(control);
        var track = 8 * u;
        g.fillRoundRect(middleX - track / 2 - z(1), top - z(1), track + z(2), height + z(2), track, LINE);
        g.fillRoundRect(middleX - track / 2, top, track, height, track, 0xFF060709);
        if (light != 0) {
            var inner = middleX + light * 23.5f * u;
            for (var piece = 0; piece < 5; piece++) {
                var pieceTop = 14 + piece * 46f;
                for (var at = pieceTop; at < pieceTop + 40; at += 1) {
                    var wide = (26 - 21 * (at - 14) / 225) * u;
                    g.fillRoundRect(light < 0 ? inner - wide : inner, top + at * u, wide, 2.5f * u, 0, color);
                }
            }
            setFont(true, 14);
            centered(name, inner + light * 13 * u, top + 2 * u, z(30), color);
        }
        var half = 17 * u;
        var cap = 24 * u;
        var capTop = top + (height - cap) * (1 - (control.level() < 0 ? 0.5f : control.level()));
        g.fillRoundRect(middleX - half - z(1), capTop - z(1), 2 * half + z(2), cap + z(2), z(9), 0xFF050608);
        g.fillRoundRect(middleX - half, capTop, 2 * half, cap, z(8), middleX, capTop, used ? 0xFF5A616E : 0xFF30353F, middleX, capTop + cap, used ? 0xFF262A32 : 0xFF1A1D23);
        g.fillRoundRect(middleX - half + z(5), capTop + cap / 2 - z(1.5f), 2 * half - z(10), z(3), z(2), used ? 0xFFF2F4F8 : FAINT);
    }

    private void button(Control control, float middleX, float middleY) {
        var side = z(66);
        var used = !control.lines().isEmpty();
        g.fillRoundRect(middleX - side / 2 - z(2), middleY - side / 2 - z(2), side + z(4), side + z(4), z(16), lightOf(control));
        g.fillRoundRect(middleX - side / 2, middleY - side / 2, side, side, z(13), middleX, middleY - side / 2, used ? 0xFF3C424C : 0xFF23272F, middleX, middleY + side / 2, 0xFF1A1D23);
        setFont(true, SMALL);
        centered(control.label(), middleX, middleY, side - z(6), used ? text : FAINT);
    }

    // ── a device drawn from a template ───────────────────────────────────────

    /** The device with the names of its controls, those that do something lit up, and a list that goes by the same names. */
    private Size picture(DeviceLayout layout, float left, float top) {
        var controls = map.rows().stream().flatMap(List::stream).toList();
        var used = new HashSet<DeviceLayout.Item>();
        controls.forEach(control -> used.add(control.position()));
        var wide = layout.width() > layout.height() * 1.4;
        var unit = (float) Math.min((wide ? 1100 : 640) / layout.width(), (wide ? 380 : 740) / layout.height());
        var width = z((float) layout.width() * unit);
        var height = z((float) layout.height() * unit);
        device(layout, used, left, top, z(unit));
        names = nameWidth(controls);
        if (wide) {
            var all = (float) controls.stream().mapToDouble(c -> entry(c, 0, 0, false) + z(2)).sum();
            var columns = Math.max(Math.max(1, (int) (width / z(LIST_WIDTH))), (int) Math.ceil(all / z(520)));
            var tallest = (float) controls.stream().mapToDouble(c -> entry(c, 0, 0, false)).max().orElse(0);
            var list = list(controls, layout, left, top + height + z(20), all / columns + tallest);
            return new Size(Math.max(width, list.width), height + z(20) + list.height);
        }
        var list = list(controls, layout, left + width + z(PAD), top, height);
        return new Size(width + z(PAD) + list.width, Math.max(height, list.height));
    }

    /** The controls with what they do, in columns no higher than {@code most}, a little apart where the device has its next row. */
    private Size list(List<Control> controls, DeviceLayout layout, float left, float top, float most) {
        if (controls.isEmpty()) {
            setFont(false, MAIN);
            string("No control has an action yet", left, top + g.ascent(), muted);
            return new Size(z(LIST_WIDTH), g.ascent() + g.descent());
        }
        var x = left;
        var y = top;
        var column = 0f;
        var height = 0f;
        for (var i = 0; i < controls.size(); i++) {
            var control = controls.get(i);
            if (y > top && Math.abs(middle(control) - middle(controls.get(i - 1))) > layout.height() / 25) {
                y += z(ROW_GAP);
            }
            if (y > top && y + entry(control, 0, 0, false) > top + most + 1) {
                x += column + z(COLUMN_GAP);
                y = top;
                column = 0;
            }
            y += entry(control, x, y, true);
            column = Math.max(column, entryWidth(control));
            height = Math.max(height, y - top);
        }
        return new Size(x - left + column, height);
    }

    private static double middle(Control control) {
        return control.position().y() + Math.min(control.position().h(), control.position().w()) / 2;
    }

    private float nameWidth(List<Control> controls) {
        setFont(true, SMALL);
        return Math.min(z(130), (float) controls.stream().mapToDouble(c -> g.stringWidth(c.label())).max().orElse(0)) + z(14 + 12);
    }

    private float entry(Control control, float x, float y, boolean paint) {
        setFont(true, SMALL);
        if (paint) {
            var name = cut(control.label(), z(130));
            var high = z(20);
            box(x, y, g.stringWidth(name) + z(14), high, accent, ACTIVE);
            string(name, x + z(7), y + high / 2 + (g.ascent() - g.descent()) / 2f, text);
        }
        var at = y;
        var left = x + names;
        var width = z(LIST_WIDTH) - names;
        for (var line : control.lines()) {
            var tag = line.how().isBlank() ? 0 : z(TAG_WIDTH);
            setFont(tag == 0, tag == 0 ? MAIN : SMALL);
            if (paint) {
                string(line.how(), left, at + g.ascent(), faded(text, 0.5f));
            }
            for (var part : wrap(line.text(), width - tag, 2)) {
                if (paint) {
                    string(part, left + tag, at + g.ascent(), tag == 0 ? text : faded(text, 0.8f));
                }
                at += g.ascent() + g.descent();
            }
        }
        if (control.state() != null) {
            setFont(false, SMALL);
            if (paint) {
                state(new State(cut(control.state().text(), width - z(14)), control.state().color()), left, at);
            }
            at += g.ascent() + g.descent();
        }
        return Math.max(at - y, z(21)) + z(5);
    }

    private float entryWidth(Control control) {
        var widest = 0f;
        for (var line : control.lines()) {
            var tag = line.how().isBlank() ? 0 : z(TAG_WIDTH);
            setFont(tag == 0, tag == 0 ? MAIN : SMALL);
            widest = Math.max(widest, g.stringWidth(line.text()) + tag);
        }
        if (control.state() != null) {
            setFont(false, SMALL);
            widest = Math.max(widest, g.stringWidth(control.state().text()) + z(14));
        }
        return Math.min(z(LIST_WIDTH), names + widest);
    }

    private void device(DeviceLayout layout, Set<DeviceLayout.Item> used, float left, float top, float unit) {
        g.fillRoundRect(left, top, (float) layout.width() * unit, (float) layout.height() * unit, z(16), CHASSIS);
        for (var printed : layout.decorations()) {
            if ("text".equals(printed.kind()) && printed.text() != null) {
                setFont(false, Math.clamp(Math.round((printed.size() == null ? printed.h() * 0.8 : printed.size()) * unit / zoom), 7, 40));
                centered(printed.text(), left + (float) (printed.x() + printed.w() / 2) * unit, top + (float) (printed.y() + printed.h() / 2) * unit, (float) printed.w() * unit, FAINT);
            }
        }
        for (var named : List.of(false, true)) { // names over everything: one can be wider than its control
            for (var item : layout.items()) {
                if (isShown(layout, item)) {
                    var x = left + (float) item.x() * unit;
                    var y = top + (float) item.y() * unit;
                    var w = (float) item.w() * unit;
                    var h = (float) item.h() * unit;
                    if (named) {
                        name(item, used.contains(item), x, y, w, h);
                    } else {
                        item(item, used.contains(item), x, y, w, h);
                    }
                }
            }
        }
    }

    /** What the control is called, as large as fits it; one in use has its name whatever its size. */
    private void name(DeviceLayout.Item item, boolean used, float x, float y, float w, float h) {
        if (!isInput(item.kind()) || !used && (item.hideLabel() || "fader".equals(item.kind()))) {
            return;
        }
        var high = "fader".equals(item.kind()) ? Math.min(w, h) * 0.6f : h;
        for (var size = 13; size >= 7; size--) {
            setFont(used, size);
            var lines = wrap(item.label(), w - z(3), 2);
            var line = (g.ascent() + g.descent()) * 0.86f;
            if (lines.size() * line <= high && String.join(" ", lines).equals(item.label())) {
                for (var i = 0; i < lines.size(); i++) {
                    centered(lines.get(i), x + w / 2, y + h / 2 + (i - (lines.size() - 1) / 2f) * line, w, used ? text : FAINT);
                }
                return;
            }
        }
        if (used) {
            setFont(true, 10);
            var wide = g.stringWidth(item.label()) + z(10);
            box(x + (w - wide) / 2, y + (h - z(16)) / 2, wide, z(16), accent, ACTIVE);
            centered(item.label(), x + w / 2, y + h / 2, wide, text);
        }
    }

    /** Controls of the device's other functions share a place with those of its normal one, which are the ones drawn. */
    private static boolean isShown(DeviceLayout layout, DeviceLayout.Item item) {
        return item.worksIn() == null || layout.functions().isEmpty() || item.worksIn().equals(layout.functions().getFirst().id());
    }

    private void item(DeviceLayout.Item item, boolean used, float x, float y, float w, float h) {
        var edge = used ? accent : LINE;
        var fill = used ? ACTIVE : RAISED;
        switch (item.kind()) {
            case "knob", "encoder", "wheel" -> {
                var side = Math.min(w, h);
                circle(x + w / 2, y + h / 2, side, edge);
                circle(x + w / 2, y + h / 2, side - z(3), fill);
            }
            case "led" -> circle(x + w / 2, y + h / 2, Math.min(w, h) * 0.6f, LINE);
            case "fader" -> {
                var upright = h >= w;
                var across = Math.min(w, h);
                g.fillRoundRect(upright ? x + w * 0.4f : x, upright ? y : y + h * 0.4f, upright ? w * 0.2f : w, upright ? h : h * 0.2f, across * 0.2f, used ? edge : 0xFF08090C);
                var length = across * 0.6f;
                box(upright ? x : x + (w - length) / 2, upright ? y + (h - length) / 2 : y, upright ? w : length, upright ? length : h, edge, fill);
            }
            case "display", "segmentDisplay", "meter" -> box(x, y, w, h, LINE, 0xFF08090C);
            default -> box(x, y, w, h, edge, fill);
        }
    }

    private void box(float x, float y, float w, float h, int edge, int fill) {
        var line = z(1.5f);
        g.fillRoundRect(x, y, w, h, z(8), edge);
        g.fillRoundRect(x + line, y + line, w - 2 * line, h - 2 * line, z(6), fill);
    }

    // ── text and shapes ──────────────────────────────────────────────────────

    private void circle(float middleX, float middleY, float size, int color) {
        g.fillCircle(middleX - size / 2, middleY - size / 2, size, color);
    }

    /** A circle whose color runs from its top left to its bottom right. */
    private void disc(float middleX, float middleY, float size, int from, int to) {
        var half = size / 2;
        g.fillRoundRect(middleX - half, middleY - half, size, size, size, middleX - half * 0.5f, middleY - half, from, middleX + half * 0.5f, middleY + half, to);
    }

    private void line(float x1, float y1, float x2, float y2, int color) {
        line(x1, y1, x2, y2, z(2), color);
    }

    private void line(float x1, float y1, float x2, float y2, float thick, int color) {
        if (x1 == x2 || y1 == y2) {
            g.fillRoundRect(Math.min(x1, x2) - thick / 2, Math.min(y1, y2) - thick / 2, Math.abs(x2 - x1) + thick, Math.abs(y2 - y1) + thick, thick, color);
            return;
        }
        var steps = (int) Math.ceil(Math.hypot(x2 - x1, y2 - y1) / (thick * 0.2)); // round ends close enough together to be a line
        for (var i = 0; i <= steps; i++) {
            circle(x1 + (x2 - x1) * i / steps, y1 + (y2 - y1) * i / steps, thick, color);
        }
    }

    private void setFont(boolean bold, int size) {
        g.setFont(font, bold, Math.max(3, Math.round(z(size))));
    }

    private void string(String line, float x, float baseline, int color) {
        if (!line.isEmpty()) {
            g.drawString(line, Math.round(x), Math.round(baseline), color);
        }
    }

    private void centered(String line, float middleX, float middleY, float width, int color) {
        var shown = cut(line, width);
        string(shown, middleX - g.stringWidth(shown) / 2f, middleY + (g.ascent() - g.descent()) / 2f, color);
    }

    private String cut(String line, float width) {
        return OverlayRenderer.ellipsize(g, line, Math.max(0, (int) width));
    }

    /** Over at most {@code most} lines, between words. */
    private List<String> wrap(String line, float width, int most) {
        if (g.stringWidth(line) <= width) {
            return List.of(line);
        }
        var first = "";
        var rest = new ArrayList<>(List.of(line.split(" ")));
        while (!rest.isEmpty() && g.stringWidth((first + " " + rest.getFirst()).strip()) <= width) {
            first = (first + " " + rest.removeFirst()).strip();
        }
        if (first.isEmpty() || most == 1) {
            return List.of(cut(line, width));
        }
        var parts = new ArrayList<>(List.of(first));
        parts.addAll(wrap(String.join(" ", rest), width, most - 1));
        return parts;
    }

    private static int faded(int color, float part) {
        return Math.round((color >>> 24) * part) << 24 | color & 0xFFFFFF;
    }

    /** Whether the overlay's drawing of {@code kind} is of something to turn, push or press. */
    static boolean isInput(@Nullable String kind) {
        return kind != null && switch (kind) {
            case "display", "segmentDisplay", "led", "meter" -> false;
            default -> true;
        };
    }
}
