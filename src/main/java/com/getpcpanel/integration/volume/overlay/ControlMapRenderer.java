package com.getpcpanel.integration.volume.overlay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.integration.volume.overlay.ControlMap.Control;
import com.getpcpanel.integration.volume.overlay.ControlMap.Kind;
import com.getpcpanel.integration.volume.overlay.ControlMap.Line;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.Canvas;
import com.getpcpanel.util.image.SystemCanvas;

/**
 * Draws a {@link ControlMap} in the overlay's colors and font. A device with a few large controls is drawn as
 * it looks, with a line from each control to what it does. One drawn from a template has too many for that: its picture numbers the controls that do something, and
 * a list beside it (or below a wide one) tells what.
 * With many in use, the ones close together on the device share a color in both.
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
    private static final int GAP = 12;
    private static final int TITLE = 20;
    private static final int MAIN = 15;
    private static final int SMALL = 13;
    private static final int TAG_WIDTH = 52;
    private static final int NAME = 18;
    private static final int KNOB = 92;
    private static final int FADER = 170;
    private static final int CAP_WIDTH = 40;
    /** Between the device's side and its controls, and under its last row the room for the logo. */
    private static final int EDGE = 32;
    private static final int LOGO = 76;
    private static final int ROW_GAP = 34;
    /** What the controls do beside the device, and the lines to it. */
    private static final int TEXT_WIDTH = 250;
    private static final int GUTTER = 44;
    private static final int LIST_WIDTH = 340;
    private static final int BADGE = 20;
    private static final int LABEL_WIDTH = 84;
    private static final int LIST_INDENT = BADGE + 8 + LABEL_WIDTH;
    private static final int GROUP_GAP = 12;
    /** With more controls in use than this, the ones close together share a color. */
    private static final int FEW = 10;
    private static final int[] GROUP_COLORS = { 0xFFFFB020, 0xFF45C8F2, 0xFF4ADE80, 0xFFB79CFF, 0xFFFF8585, 0xFFF9E154 };

    private static final int CHASSIS = 0xFF0F1115;
    private static final int RAISED = 0xFF1E2128;
    private static final int LINE = 0xFF343944;
    private static final int ACTIVE = 0xFF353B47;
    private static final int UNLIT = 0xFF3A3F4A;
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
        var body = map.layout() == null ? panel(z(PAD), top) : picture(map.layout(), z(PAD), top);
        header(z(PAD), body.width);
        return new Size(body.width + 2 * z(PAD), top + body.height + z(PAD));
    }

    private void header(float x, float width) {
        setFont(true, TITLE);
        var baseline = z(PAD) + g.ascent();
        var title = cut(map.title(), width * 0.6f);
        string(title, x, baseline, text);
        var used = g.stringWidth(title) + z(GAP * 2);
        setFont(false, MAIN);
        var subtitle = cut(map.subtitle(), width - used);
        string(subtitle, x + width - g.stringWidth(subtitle), baseline, muted);
    }

    // ── a few large controls ─────────────────────────────────────────────────

    /**
     * What a control does, beside the device.
     *
     * @param x      where its line starts: the control's side, or its middle for one whose line goes around others
     * @param y      where its line starts
     * @param exit   how high its line leaves the device
     * @param height how high the texts are
     */
    private record Callout(Control control, boolean left, float x, float y, float exit, float height) {
    }

    /**
     * The device as it looks, with lines from its controls to what they do: under a single row, else on both sides. A
     * control with others between it and the side has its line go under them.
     */
    private Size panel(float left, float top) {
        if (map.rows().size() <= 1) {
            return singleRow(left, top);
        }
        var inner = 0f;
        for (var row : map.rows()) {
            inner = Math.max(inner, (float) row.stream().mapToDouble(c -> z(pitch(c))).sum());
        }
        var width = inner + 2 * z(EDGE);
        var chassis = left + z(TEXT_WIDTH + GUTTER);
        var callouts = new ArrayList<Callout>();
        var middles = new ArrayList<Float>();
        var y = top + z(EDGE);
        for (var row : map.rows()) {
            var height = rowHeight(row);
            var middle = y + height / 2;
            middles.add(middle);
            for (var i = 0; i < row.size(); i++) {
                var control = row.get(i);
                if (control.lines().isEmpty()) {
                    continue;
                }
                var x = chassis + z(EDGE) + inner * (i + 0.5f) / row.size();
                var fromLeft = i;
                var fromRight = row.size() - 1 - i;
                var toLeft = fromLeft == fromRight ? callouts.stream().filter(Callout::left).count() * 2 <= callouts.size() : fromLeft < fromRight;
                var between = toLeft ? fromLeft : fromRight;
                var side = z(control.kind() == Kind.SLIDER ? CAP_WIDTH / 2f + 5 : KNOB / 2f + 5) * (toLeft ? -1 : 1);
                var exit = between == 0 ? middle : y + height + z(5 + between * 11);
                callouts.add(new Callout(control, toLeft, between == 0 ? x + side : x, between == 0 ? middle : y + height + z(3), exit,
                        texts(control, 0, 0, Side.LEFT, z(TEXT_WIDTH), false)));
            }
            y += height + z(ROW_GAP);
        }
        var height = y - z(ROW_GAP) + z(map.logo() ? LOGO : EDGE) - top;
        var bottom = Math.max(top + height, Math.max(callouts(callouts, true, top, chassis, width, false), callouts(callouts, false, top, chassis, width, false)));
        chassis(chassis, top, width, height);
        callouts(callouts, true, top, chassis, width, true);
        callouts(callouts, false, top, chassis, width, true);
        for (var r = 0; r < middles.size(); r++) {
            var row = map.rows().get(r);
            for (var i = 0; i < row.size(); i++) {
                control(row.get(i), chassis + z(EDGE) + inner * (i + 0.5f) / row.size(), middles.get(r));
            }
        }
        if (map.logo()) {
            logo(chassis + width / 2, top + height - z(LOGO / 2f - 4));
        }
        return new Size(width + 2 * z(TEXT_WIDTH + GUTTER), Math.max(height, bottom - top));
    }

    /** The texts on one side of the device, each as near to its line as the ones above and below allow; where the last one ends. */
    private float callouts(List<Callout> all, boolean left, float top, float chassis, float width, boolean paint) {
        var side = all.stream().filter(c -> c.left() == left).sorted(Comparator.comparingDouble(Callout::exit)).toList();
        setFont(true, NAME);
        var firstLine = (g.ascent() + g.descent()) / 2f;
        var tops = new float[side.size()];
        var y = top;
        for (var i = 0; i < tops.length; i++) {
            tops[i] = Math.max(y, side.get(i).exit() - firstLine);
            y = tops[i] + side.get(i).height() + z(GAP);
        }
        var end = y - z(GAP);
        if (!paint) {
            return end;
        }
        var edge = left ? chassis : chassis + width;
        var text = left ? edge - z(GUTTER) : edge + z(GUTTER);
        for (var i = 0; i < tops.length; i++) {
            var callout = side.get(i);
            var color = lightOf(callout.control());
            var middle = tops[i] + firstLine;
            line(callout.x(), callout.y(), callout.x(), callout.exit(), color);
            line(callout.x(), callout.exit(), edge, callout.exit(), color);
            line(edge, callout.exit(), left ? text + z(12) : text - z(12), middle, color);
            line(left ? text + z(12) : text - z(12), middle, left ? text + z(7) : text - z(7), middle, color);
            texts(callout.control(), left ? text - z(TEXT_WIDTH) : text, tops[i], left ? Side.RIGHT : Side.LEFT, z(TEXT_WIDTH), true);
        }
        return end;
    }

    private Size singleRow(float left, float top) {
        var row = map.rows().isEmpty() ? List.<Control>of() : map.rows().getFirst();
        var column = z(Math.clamp(1200 / Math.max(1, row.size()), 120, 200));
        var width = Math.max(z(440), column * row.size());
        var controls = rowHeight(row);
        var height = controls + 2 * z(EDGE);
        chassis(left, top, width, height);
        var textTop = top + height + z(26);
        var highest = 0f;
        for (var i = 0; i < row.size(); i++) {
            var control = row.get(i);
            var x = left + width * (i + 0.5f) / row.size();
            if (!control.lines().isEmpty()) {
                line(x, top + z(EDGE) + controls + z(5), x, textTop - z(6), lightOf(control));
                highest = Math.max(highest, texts(control, x - column / 2 + z(8), textTop, Side.MIDDLE, column - z(16), true));
            }
            control(control, x, top + z(EDGE) + controls / 2);
        }
        return new Size(width, height + (highest == 0 ? 0 : z(26) + highest));
    }

    private static int pitch(Control control) {
        return control.kind() == Kind.KNOB ? 132 : 92;
    }

    private float rowHeight(List<Control> row) {
        return z(row.stream().anyMatch(c -> c.kind() == Kind.SLIDER) ? FADER : KNOB);
    }

    private enum Side {
        LEFT, MIDDLE, RIGHT
    }

    /** What a control does: the first large, how else it is used under it. How high that is. */
    private float texts(Control control, float x, float y, Side side, float width, boolean paint) {
        var at = y;
        for (var line : control.lines()) {
            var first = at == y;
            var how = line.how().isBlank() ? "" : line.how() + "  ";
            setFont(first, first ? NAME : MAIN);
            var picture = first && control.icon() != null ? z(NAME + 10) : 0;
            var before = picture + g.stringWidth(how);
            var height = g.ascent() + g.descent();
            var parts = wrap(line.text(), width - before, 3);
            for (var i = 0; i < parts.size(); i++) {
                if (paint) {
                    var lead = i == 0 || side == Side.LEFT ? before : 0;
                    var room = width - lead - g.stringWidth(parts.get(i));
                    var start = x + switch (side) {
                        case LEFT -> 0;
                        case MIDDLE -> room / 2;
                        case RIGHT -> room;
                    };
                    if (i == 0) {
                        if (picture > 0) {
                            var size = Math.round(z(NAME + 4));
                            g.drawImage(control.icon(), Math.round(start), Math.round(at + (height - size) / 2f), size, size);
                        }
                        string(how, start + picture, at + g.ascent(), muted);
                    }
                    string(parts.get(i), start + lead, at + g.ascent(), first ? text : faded(text, 0.85f));
                }
                at += height;
            }
            at += z(2);
        }
        return at - y;
    }

    private int lightOf(Control control) {
        if (control.lines().isEmpty()) {
            return UNLIT;
        }
        var color = OverlayRenderer.parseColor(control.color());
        var bright = color != null && Math.max(color >> 16 & 0xFF, Math.max(color >> 8 & 0xFF, color & 0xFF)) > 40;
        return bright ? color | 0xFF000000 : accent;
    }

    private void chassis(float x, float y, float width, float height) {
        g.fillRoundRect(x - z(1), y - z(1), width + z(2), height + z(2), z(45), LINE);
        g.fillRoundRect(x, y, width, height, z(44), x, y, 0xFF16181E, x, y + height, 0xFF0B0C10);
    }

    private void logo(float middleX, float middleY) {
        setFont(true, 17);
        centered("PC", middleX, middleY - z(8), z(60), muted);
        setFont(true, 10);
        centered("Panel", middleX, middleY + z(6), z(60), muted);
    }

    private void control(Control control, float middleX, float middleY) {
        switch (control.kind()) {
            case KNOB -> knob(control, middleX, middleY);
            case SLIDER -> slider(control, middleX, middleY - z(FADER / 2f));
            case BUTTON -> button(control, middleX, middleY);
        }
    }

    private void knob(Control control, float middleX, float middleY) {
        var used = !control.lines().isEmpty();
        var light = lightOf(control);
        if (used) {
            for (var glow = 5; glow > 0; glow--) {
                circle(middleX, middleY, z(KNOB + glow * 5), faded(light, 0.05f));
            }
        }
        circle(middleX, middleY, z(KNOB), light);
        circle(middleX, middleY, z(KNOB - 9), 0xFF0E1014);
        var cap = z(KNOB - 24);
        circle(middleX, middleY, cap + z(2), 0xFF050608);
        disc(middleX, middleY, cap, used ? 0xFF4A515D : 0xFF2C313A, used ? 0xFF1C1F26 : 0xFF15181D);
        disc(middleX, middleY, cap - z(8), used ? 0xFF343A44 : 0xFF23272F, used ? 0xFF22262E : 0xFF181B21);
        if (control.level() >= 0) {
            var angle = Math.toRadians(-135 + control.level() * 270.0);
            var x = (float) Math.sin(angle);
            var y = -(float) Math.cos(angle);
            var from = cap / 2 - z(18);
            var to = cap / 2 - z(5);
            line(middleX + x * from, middleY + y * from, middleX + x * to, middleY + y * to, z(4), used ? 0xFFF2F4F8 : FAINT);
        }
    }

    private void slider(Control control, float middleX, float top) {
        var used = !control.lines().isEmpty();
        var light = lightOf(control);
        var height = z(FADER);
        var track = z(10);
        var cap = z(26);
        var level = control.level() < 0 ? 0.5f : control.level();
        var capTop = top + (height - cap) * (1 - level);
        g.fillRoundRect(middleX - track / 2 - z(1), top - z(1), track + z(2), height + z(2), track, LINE);
        g.fillRoundRect(middleX - track / 2, top, track, height, track, 0xFF08090C);
        if (used) {
            for (var glow = 3; glow > 0; glow--) {
                g.fillRoundRect(middleX - track / 2 - z(glow * 3), capTop, track + z(glow * 6), top + height - capTop, track + z(glow * 6), faded(light, 0.07f));
            }
            g.fillRoundRect(middleX - track / 2, capTop, track, top + height - capTop, track, middleX, capTop, light, middleX, top + height, faded(light, 0.55f));
        }
        var half = z(CAP_WIDTH / 2f);
        g.fillRoundRect(middleX - half - z(1), capTop - z(1), 2 * half + z(2), cap + z(2), z(10), 0xFF050608);
        g.fillRoundRect(middleX - half, capTop, 2 * half, cap, z(9), middleX, capTop, used ? 0xFF5A616E : 0xFF30353F, middleX, capTop + cap, used ? 0xFF262A32 : 0xFF1A1D23);
        g.fillRoundRect(middleX - half + z(5), capTop + cap / 2 - z(1.5f), 2 * half - z(10), z(3), z(2), used ? 0xFFF2F4F8 : FAINT);
    }

    private void button(Control control, float middleX, float middleY) {
        var side = z(KNOB * 0.75f);
        var used = !control.lines().isEmpty();
        g.fillRoundRect(middleX - side / 2 - z(2), middleY - side / 2 - z(2), side + z(4), side + z(4), z(16), lightOf(control));
        g.fillRoundRect(middleX - side / 2, middleY - side / 2, side, side, z(13), middleX, middleY - side / 2, used ? 0xFF3C424C : 0xFF23272F, middleX, middleY + side / 2, 0xFF1A1D23);
        setFont(true, SMALL);
        centered(control.label(), middleX, middleY, side - z(6), used ? text : FAINT);
    }

    // ── a device drawn from a template ───────────────────────────────────────

    /** The number a control has in the picture and in the list, and the color that goes with it. */
    private record Mark(int number, int color) {
    }

    private Size picture(DeviceLayout layout, float left, float top) {
        var controls = map.rows().stream().flatMap(List::stream).toList();
        var many = controls.size() > FEW;
        var groups = many ? groups(controls, layout) : List.of(controls);
        var marks = new IdentityHashMap<DeviceLayout.Item, Mark>();
        for (var i = 0; i < groups.size(); i++) {
            for (var control : groups.get(i)) {
                marks.put(control.position(), new Mark(marks.size() + 1, many ? GROUP_COLORS[i % GROUP_COLORS.length] : accent));
            }
        }
        var wide = layout.width() > layout.height() * 1.4;
        var unit = (float) Math.min((wide ? many ? 1100 : 860 : 560) / layout.width(), (wide ? 340 : many ? 720 : 560) / layout.height());
        var width = z((float) layout.width() * unit);
        var height = z((float) layout.height() * unit);
        device(layout, marks, left, top, z(unit));
        if (wide) {
            var all = (float) controls.stream().mapToDouble(c -> entry(c, null, 0, 0, false)).sum() + groups.size() * z(GROUP_GAP);
            var columns = Math.max(Math.max(1, (int) (width / z(LIST_WIDTH))), (int) Math.ceil(all / z(520)));
            var tallest = (float) controls.stream().mapToDouble(c -> entry(c, null, 0, 0, false)).max().orElse(0);
            var list = list(groups, marks, left, top + height + z(20), all / columns + tallest, false);
            return new Size(Math.max(width, list.width), height + z(20) + list.height);
        }
        var list = list(groups, marks, left + width + z(PAD), top, height, true);
        return new Size(width + z(PAD) + list.width, Math.max(height, list.height));
    }

    /** The controls that sit close together on the device; a large block of them, such as a field of pads, by its rows. */
    private static List<List<Control>> groups(List<Control> controls, DeviceLayout layout) {
        var left = new ArrayList<>(controls);
        var groups = new ArrayList<List<Control>>();
        while (!left.isEmpty()) {
            var group = new ArrayList<>(List.of(left.removeFirst()));
            for (var i = 0; i < group.size(); i++) {
                var member = group.get(i).position();
                var close = left.stream().filter(other -> areClose(member, other.position())).toList();
                group.addAll(close);
                left.removeAll(close);
            }
            group.sort(Comparator.comparingInt(controls::indexOf));
            if (group.size() <= FEW) {
                groups.add(group);
                continue;
            }
            List<Control> row = new ArrayList<>();
            for (var control : group) {
                if (!row.isEmpty() && Math.abs(middle(control) - middle(row.getLast())) > layout.height() / 25) {
                    groups.add(row);
                    row = new ArrayList<>();
                }
                row.add(control);
            }
            groups.add(row);
        }
        return groups;
    }

    private static double middle(Control control) {
        return control.position().y() + control.position().h() / 2;
    }

    private static boolean areClose(DeviceLayout.Item a, DeviceLayout.Item b) {
        var across = Math.max(a.x(), b.x()) - Math.min(a.x() + a.w(), b.x() + b.w());
        var down = Math.max(a.y(), b.y()) - Math.min(a.y() + a.h(), b.y() + b.h());
        var least = Math.min(Math.min(a.w(), a.h()), Math.min(b.w(), b.h()));
        return Math.max(across, down) < 0.75 * least;
    }

    /** The controls with what they do, in columns no higher than {@code most}; with {@code keepGroups} a group stays in one when it fits. */
    private Size list(List<List<Control>> groups, Map<DeviceLayout.Item, Mark> marks, float left, float top, float most, boolean keepGroups) {
        if (marks.isEmpty()) {
            setFont(false, MAIN);
            string("No control has an action yet", left, top + g.ascent(), muted);
            return new Size(z(LIST_WIDTH), g.ascent() + g.descent());
        }
        var x = left;
        var y = top;
        var column = 0f;
        var height = 0f;
        for (var group : groups) {
            var whole = (float) group.stream().mapToDouble(c -> entry(c, null, 0, 0, false)).sum();
            var together = keepGroups && whole <= most;
            if (y > top) {
                y += z(GROUP_GAP);
            }
            for (var i = 0; i < group.size(); i++) {
                var control = group.get(i);
                var needed = together && i == 0 ? whole : entry(control, null, 0, 0, false);
                if (y > top && y + needed > top + most + 1 && !(together && i > 0)) {
                    x += column + z(PAD);
                    y = top;
                    column = 0;
                }
                y += entry(control, marks.get(control.position()), x, y, true);
                column = Math.max(column, entryWidth(control));
                height = Math.max(height, y - top);
            }
        }
        return new Size(x - left + column, height);
    }

    private float entry(Control control, @Nullable Mark mark, float x, float y, boolean paint) {
        if (paint && mark != null) {
            badge(mark, x + z(BADGE / 2f), y + z(BADGE / 2f), z(BADGE));
            setFont(false, SMALL);
            string(cut(control.label(), z(LABEL_WIDTH - 8)), x + z(BADGE + 8), y + z(BADGE / 2f) + (g.ascent() - g.descent()) / 2f, muted);
        }
        var at = y + z(1);
        for (var line : control.lines()) {
            at += taggedLine(line, x + z(LIST_INDENT), at, z(LIST_WIDTH - LIST_INDENT), sizeOf(line), paint);
        }
        return Math.max(at - y, z(BADGE)) + z(5);
    }

    private static int sizeOf(Line line) {
        return line.how().isBlank() ? MAIN - 1 : SMALL;
    }

    private float entryWidth(Control control) {
        var widest = 0f;
        for (var line : control.lines()) {
            setFont(line.how().isBlank(), sizeOf(line));
            widest = Math.max(widest, g.stringWidth(line.text()) + (line.how().isBlank() ? 0 : z(TAG_WIDTH)));
        }
        return Math.min(z(LIST_WIDTH), z(LIST_INDENT) + widest);
    }

    /** How the control is used, and what that does beside it. */
    private float taggedLine(Line line, float x, float y, float width, int size, boolean paint) {
        var indent = line.how().isBlank() ? 0 : z(TAG_WIDTH);
        setFont(line.how().isBlank(), size);
        var height = g.ascent() + g.descent();
        if (paint) {
            string(line.how(), x, y + g.ascent(), muted);
        }
        var at = y;
        for (var part : wrap(line.text(), width - indent)) {
            if (paint) {
                string(part, x + indent, at + g.ascent(), text);
            }
            at += height;
        }
        return at - y + z(3);
    }

    private void badge(Mark mark, float middleX, float middleY, float size) {
        var color = mark.color();
        circle(middleX, middleY, size, color);
        setFont(true, Math.round(size / zoom * 0.58f));
        var light = (color >> 16 & 0xFF) * 0.3 + (color >> 8 & 0xFF) * 0.59 + (color & 0xFF) * 0.11 > 140;
        var label = String.valueOf(mark.number());
        string(label, middleX - g.stringWidth(label) / 2f, middleY + (g.ascent() - g.descent()) / 2f, light ? 0xFF14161B : 0xFFFFFFFF);
    }

    private void device(DeviceLayout layout, Map<DeviceLayout.Item, Mark> marks, float left, float top, float unit) {
        g.fillRoundRect(left, top, (float) layout.width() * unit, (float) layout.height() * unit, z(16), CHASSIS);
        for (var printed : layout.decorations()) {
            if ("text".equals(printed.kind()) && printed.text() != null) {
                setFont(false, Math.clamp(Math.round((printed.size() == null ? printed.h() * 0.8 : printed.size()) * unit / zoom), 7, 40));
                centered(printed.text(), left + (float) (printed.x() + printed.w() / 2) * unit, top + (float) (printed.y() + printed.h() / 2) * unit, (float) printed.w() * unit, FAINT);
            }
        }
        for (var item : layout.items()) {
            if (isShown(layout, item)) {
                item(item, marks.get(item), left + (float) item.x() * unit, top + (float) item.y() * unit, (float) item.w() * unit, (float) item.h() * unit);
            }
        }
        for (var item : layout.items()) { // over everything: a number can be larger than its control
            var mark = marks.get(item);
            if (mark != null && isShown(layout, item)) {
                badge(mark, left + (float) (item.x() + item.w() / 2) * unit, top + (float) (item.y() + item.h() / 2) * unit, z(BADGE));
            }
        }
    }

    /** Controls of the device's other functions share a place with those of its normal one, which are the ones drawn. */
    private static boolean isShown(DeviceLayout layout, DeviceLayout.Item item) {
        return item.worksIn() == null || layout.functions().isEmpty() || item.worksIn().equals(layout.functions().getFirst().id());
    }

    private void item(DeviceLayout.Item item, @Nullable Mark mark, float x, float y, float w, float h) {
        var used = mark != null;
        var edge = used ? mark.color() : LINE;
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
            default -> {
                box(x, y, w, h, edge, fill);
                if (!used && !item.hideLabel() && h >= z(14)) {
                    setFont(false, 10);
                    centered(item.label(), x + w / 2, y + h / 2, w - z(4), FAINT);
                }
            }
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

    /** Over at most two lines, between words. */
    private List<String> wrap(String line, float width) {
        return wrap(line, width, 2);
    }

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
