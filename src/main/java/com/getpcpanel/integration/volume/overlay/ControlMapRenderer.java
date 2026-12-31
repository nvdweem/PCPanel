package com.getpcpanel.integration.volume.overlay;

import java.util.ArrayList;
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
 * Draws a {@link ControlMap} in the overlay's colors and font. A device with a few large controls has what each does
 * right under it. One drawn from a template has too many for that: its picture numbers the controls that do something, and
 * a list beside it (or below a wide one) tells what.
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
    private static final int PICTURE = 72;
    private static final int SLIDER_PICTURE = 104;
    private static final int LIST_WIDTH = 340;
    private static final int BADGE = 20;
    private static final int LABEL_WIDTH = 84;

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
        var body = map.layout() == null ? cells(z(PAD), top) : picture(map.layout(), z(PAD), top);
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

    private static int cellWidth(Control control) {
        return control.kind() == Kind.KNOB ? 190 : 160;
    }

    private Size cells(float left, float top) {
        var width = z(440);
        for (var row : map.rows()) {
            width = Math.max(width, (float) row.stream().mapToDouble(c -> z(cellWidth(c) + GAP)).sum() - z(GAP));
        }
        var y = top;
        for (var row : map.rows()) {
            var height = 0f;
            for (var control : row) {
                height = Math.max(height, cell(control, 0, 0, false));
            }
            for (var i = 0; i < row.size(); i++) {
                var control = row.get(i);
                var cellWidth = z(cellWidth(control));
                var x = row.size() == 1 ? left + (width - cellWidth) / 2 : left + (width - cellWidth) * i / (row.size() - 1);
                if (row.size() == 2) { // as far from the sides as from each other, like the top knobs of a PCPanel Pro
                    x = left + width * (i * 2 + 1) / 4 - cellWidth / 2;
                }
                if (!control.lines().isEmpty()) {
                    g.fillRoundRect(x, y, cellWidth, height, z(20), faded(text, 0.06f));
                }
                cell(control, x, y, true);
            }
            y += height + z(GAP);
        }
        return new Size(width, y - top - z(GAP));
    }

    /** A control with what it does under it; how high that is. */
    private float cell(Control control, float x, float y, boolean paint) {
        var width = z(cellWidth(control));
        var pictureHeight = z(control.kind() == Kind.SLIDER ? SLIDER_PICTURE : PICTURE);
        if (paint) {
            var middle = x + width / 2;
            switch (control.kind()) {
                case KNOB -> knob(control, middle, y + z(GAP) + pictureHeight / 2);
                case SLIDER -> slider(control, middle, y + z(GAP), pictureHeight);
                case BUTTON -> button(control, middle, y + z(GAP), pictureHeight);
            }
        }
        var height = z(GAP) + pictureHeight + z(8);
        for (var line : control.lines()) {
            height += line.how().isBlank()
                    ? mainLine(line.text(), x + z(10), y + height, width - z(20), paint)
                    : taggedLine(line, x + z(10), y + height, width - z(20), SMALL, paint);
        }
        return height + z(GAP);
    }

    private float mainLine(String line, float x, float y, float width, boolean paint) {
        setFont(true, MAIN);
        var height = g.ascent() + g.descent();
        var at = y;
        for (var part : wrap(line, width)) {
            if (paint) {
                string(part, x + (width - g.stringWidth(part)) / 2, at + g.ascent(), text);
            }
            at += height;
        }
        return at - y + z(4);
    }

    /** How the control is used, and what that does beside it. */
    private float taggedLine(Line line, float x, float y, float width, int size, boolean paint) {
        var indent = line.how().isBlank() ? 0 : z(TAG_WIDTH);
        setFont(line.how().isBlank(), size);
        var height = g.ascent() + g.descent();
        if (paint) {
            string(line.how(), x, y + g.ascent(), accent);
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

    private int lightOf(Control control) {
        if (control.lines().isEmpty()) {
            return UNLIT;
        }
        var color = OverlayRenderer.parseColor(control.color());
        var bright = color != null && Math.max(color >> 16 & 0xFF, Math.max(color >> 8 & 0xFF, color & 0xFF)) > 40;
        return bright ? color | 0xFF000000 : accent;
    }

    private void knob(Control control, float middleX, float middleY) {
        var dots = 21;
        var ring = z(PICTURE / 2f - 3);
        var light = lightOf(control);
        for (var i = 0; i < dots; i++) {
            var angle = Math.toRadians(-135 + i * 270.0 / (dots - 1));
            var lit = control.level() < 0 || i <= control.level() * (dots - 1);
            circle(middleX + ring * (float) Math.sin(angle), middleY - ring * (float) Math.cos(angle), z(5), lit ? light : UNLIT);
        }
        circle(middleX, middleY, z(PICTURE - 20), LINE);
        circle(middleX, middleY, z(PICTURE - 23), RAISED);
        if (!icon(control, middleX, middleY) && control.level() >= 0) {
            var angle = Math.toRadians(-135 + control.level() * 270.0);
            circle(middleX + z(17) * (float) Math.sin(angle), middleY - z(17) * (float) Math.cos(angle), z(7), control.lines().isEmpty() ? FAINT : text);
        }
    }

    private void slider(Control control, float middleX, float top, float height) {
        var track = z(10);
        var cap = z(18);
        var level = control.level() < 0 ? 0.5f : control.level();
        var capTop = top + (height - cap) * (1 - level);
        g.fillRoundRect(middleX - track / 2, top, track, height, track, UNLIT);
        g.fillRoundRect(middleX - track / 2, capTop, track, top + height - capTop, track, lightOf(control));
        g.fillRoundRect(middleX - z(18), capTop, z(36), cap, z(8), control.lines().isEmpty() ? FAINT : text);
        g.fillRoundRect(middleX - z(12), capTop + cap / 2 - z(1), z(24), z(2), 0, RAISED);
        icon(control, middleX + z(40), top + height / 2);
    }

    private void button(Control control, float middleX, float top, float height) {
        var side = height * 0.8f;
        g.fillRoundRect(middleX - side / 2, top + (height - side) / 2, side, side, z(12), control.lines().isEmpty() ? RAISED : ACTIVE);
        if (!icon(control, middleX, top + height / 2)) {
            setFont(true, SMALL);
            centered(control.label(), middleX, top + height / 2, side - z(6), control.lines().isEmpty() ? FAINT : text);
        }
    }

    private boolean icon(Control control, float middleX, float middleY) {
        if (control.icon() == null) {
            return false;
        }
        var side = Math.round(z(28));
        g.drawImage(control.icon(), Math.round(middleX - side / 2f), Math.round(middleY - side / 2f), side, side);
        return true;
    }

    // ── a device drawn from a template ───────────────────────────────────────

    private Size picture(DeviceLayout layout, float left, float top) {
        var controls = map.rows().stream().flatMap(List::stream).toList();
        var wide = layout.width() > layout.height() * 1.4;
        var unit = (float) Math.min((wide ? 860 : 440) / layout.width(), (wide ? 340 : 560) / layout.height());
        var width = z((float) layout.width() * unit);
        var height = z((float) layout.height() * unit);
        var numbers = new IdentityHashMap<DeviceLayout.Item, Integer>();
        for (var control : controls) {
            numbers.put(control.position(), numbers.size() + 1);
        }
        device(layout, numbers, left, top, z(unit));
        if (wide) {
            var all = (float) controls.stream().mapToDouble(c -> entry(c, 0, 0, 0, false)).sum();
            var columns = Math.max(Math.max(1, (int) (width / z(LIST_WIDTH))), (int) Math.ceil(all / z(420)));
            var tallest = (float) controls.stream().mapToDouble(c -> entry(c, 0, 0, 0, false)).max().orElse(0);
            var list = list(controls, left, top + height + z(20), all / columns + tallest);
            return new Size(Math.max(width, list.width), height + z(20) + list.height);
        }
        var list = list(controls, left + width + z(PAD), top, height);
        return new Size(width + z(PAD) + list.width, Math.max(height, list.height));
    }

    /** The controls with what they do, in columns no higher than {@code most}. */
    private Size list(List<Control> controls, float left, float top, float most) {
        if (controls.isEmpty()) {
            setFont(false, MAIN);
            string("No control has an action yet", left, top + g.ascent(), muted);
            return new Size(z(LIST_WIDTH), g.ascent() + g.descent());
        }
        var x = left;
        var y = top;
        var height = 0f;
        for (var i = 0; i < controls.size(); i++) {
            var needed = entry(controls.get(i), 0, 0, 0, false);
            if (y > top && y + needed > top + most) {
                x += z(LIST_WIDTH);
                y = top;
            }
            y += entry(controls.get(i), i + 1, x, y, true);
            height = Math.max(height, y - top);
        }
        return new Size(x - left + z(LIST_WIDTH), height);
    }

    private float entry(Control control, int number, float x, float y, boolean paint) {
        if (paint) {
            badge(number, x + z(BADGE / 2f), y + z(BADGE / 2f), z(BADGE));
            setFont(false, SMALL);
            string(cut(control.label(), z(LABEL_WIDTH - 8)), x + z(BADGE + 8), y + z(BADGE / 2f) + (g.ascent() - g.descent()) / 2f, muted);
        }
        var indent = z(BADGE + 8 + LABEL_WIDTH);
        var at = y + z(1);
        for (var line : control.lines()) {
            at += taggedLine(line, x + indent, at, z(LIST_WIDTH - 12) - indent, line.how().isBlank() ? MAIN - 1 : SMALL, paint);
        }
        return Math.max(at - y, z(BADGE)) + z(5);
    }

    private void badge(int number, float middleX, float middleY, float size) {
        circle(middleX, middleY, size, accent);
        setFont(true, Math.round(size / zoom * 0.58f));
        var light = (accent >> 16 & 0xFF) * 0.3 + (accent >> 8 & 0xFF) * 0.59 + (accent & 0xFF) * 0.11 > 140;
        var label = String.valueOf(number);
        string(label, middleX - g.stringWidth(label) / 2f, middleY + (g.ascent() - g.descent()) / 2f, light ? 0xFF14161B : 0xFFFFFFFF);
    }

    private void device(DeviceLayout layout, Map<DeviceLayout.Item, Integer> numbers, float left, float top, float unit) {
        g.fillRoundRect(left, top, (float) layout.width() * unit, (float) layout.height() * unit, z(16), CHASSIS);
        for (var printed : layout.decorations()) {
            if ("text".equals(printed.kind()) && printed.text() != null) {
                setFont(false, Math.clamp(Math.round((printed.size() == null ? printed.h() * 0.8 : printed.size()) * unit / zoom), 7, 40));
                centered(printed.text(), left + (float) (printed.x() + printed.w() / 2) * unit, top + (float) (printed.y() + printed.h() / 2) * unit, (float) printed.w() * unit, FAINT);
            }
        }
        for (var item : layout.items()) {
            if (isShown(layout, item)) {
                item(item, numbers.containsKey(item), left + (float) item.x() * unit, top + (float) item.y() * unit, (float) item.w() * unit, (float) item.h() * unit);
            }
        }
        for (var item : layout.items()) { // over everything: a number can be larger than its control
            var number = numbers.get(item);
            if (number != null && isShown(layout, item)) {
                badge(number, left + (float) (item.x() + item.w() / 2) * unit, top + (float) (item.y() + item.h() / 2) * unit, z(BADGE));
            }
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
                g.fillRoundRect(upright ? x + w * 0.4f : x, upright ? y : y + h * 0.4f, upright ? w * 0.2f : w, upright ? h : h * 0.2f, across * 0.2f, used ? accent : 0xFF08090C);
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
        if (g.stringWidth(line) <= width) {
            return List.of(line);
        }
        var first = "";
        var rest = new ArrayList<>(List.of(line.split(" ")));
        while (!rest.isEmpty() && g.stringWidth((first + " " + rest.getFirst()).strip()) <= width) {
            first = (first + " " + rest.removeFirst()).strip();
        }
        return first.isEmpty() ? List.of(cut(line, width)) : List.of(first, cut(String.join(" ", rest), width));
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
