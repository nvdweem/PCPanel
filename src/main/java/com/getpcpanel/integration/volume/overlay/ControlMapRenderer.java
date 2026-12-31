package com.getpcpanel.integration.volume.overlay;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.provider.pcpanel.PanelDesign;
import com.getpcpanel.integration.volume.overlay.ControlMap.Control;
import com.getpcpanel.integration.volume.overlay.ControlMap.Kind;
import com.getpcpanel.integration.volume.overlay.ControlMap.Logo;
import com.getpcpanel.integration.volume.overlay.ControlMap.State;
import com.getpcpanel.integration.volume.overlay.OverlayPicture.Area;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.Canvas;
import com.getpcpanel.util.image.Shades;
import com.getpcpanel.util.image.SystemCanvas;

import one.util.streamex.StreamEx;

/**
 * Draws a {@link ControlMap} in the overlay's colors and font, with each device as the UI draws it: a PCPanel from its
 * {@link PanelDesign}, with a line from each control to what it does. One drawn from a template ({@link TemplatePicture}) has too many controls for that: those
 * that do something are outlined, and a list beside it (or below a wide one) tells what, going by the name or icon each has on the device.
 *
 * <p>Sizes are in units at zoom 1. The same drawing on a canvas of one pixel tells how large it becomes, since that
 * depends on how the texts wrap.
 */
final class ControlMapRenderer {
    /** How much of the free part of the screen it takes at most. */
    private static final float MOST = 0.92f;

    private static final int PAD = 28;
    private static final int TITLE = 20;
    private static final int NAME = 17;
    private static final int MAIN = 14;
    private static final int SMALL = 13;
    /** Between a line's end and the text it leads to. */
    private static final int LEAD = 8;

    /** The size of a name on a device, and the corners of its case, as on Home. */
    private static final float LABEL = 9.5f;
    private static final float CHASSIS_CORNER = 20;
    /** How much larger a PCPanel is than its design: one with sliders, and one with only knobs. */
    private static final float PRO = 1.25f;
    private static final float MINI = 2;
    /** What a knob beside the device's edge does, next to the device. */
    private static final int TEXT_WIDTH = 235;
    private static final int GUTTER = 26;

    // a control on a device without a design
    private static final float KNOB = 56;
    private static final float FADER = 128;
    private static final float LABEL_ROOM = 13;

    private static final int LIST_WIDTH = 360;
    private static final int TAG_WIDTH = 52;
    /** How large a control without a name or icon on it is in the list. */
    private static final int MARK = 28;
    private static final int COLUMN_GAP = 26;
    private static final int ROW_GAP = 9;

    /** The light of a device without lights of its own, as Home draws it. */
    private static final int NO_LIGHT = 0xFF7AA2FF;

    /**
     * What is drawn in colors of its own, as the UI has them in dark and in light ({@code styles.scss} and the drawings' components).
     *
     * @param dim       the line of a control whose light is off
     * @param edge      around a light
     * @param button    a name or icon that is on the device, in the list
     * @param capLit    a knob's cap where the light falls on it, and {@code cap} its other side; the other two are of a knob whose light is off
     * @param around    between a knob's ring and its cap
     * @param faint     the name of a control whose light is off
     */
    private record Palette(int track, int trackEdge, int panel, int line, int raised, int button, int unlit, int dim, int print, int faint, int edge,
                           int caseEdge, int caseTop, int caseBottom, int around, int capEdge, int capLit, int cap, int offLit, int off, int pointer,
                           int thumbEdge, int thumbTop, int thumbBottom) {
        private static final Palette DARK = new Palette(0xFF0B0C0F, 0xFF23262E, 0xFF14161B, 0xFF23262E, 0xFF1B1E24, 0xFF353B47, 0xFF2A2E37, 0xFF8A919D, 0xFF8A909B, 0xFF5F6671, 0,
                0xFF3A3F4B, 0xFF121419, 0xFF0C0D11, 0xFF101217, 0xFF0B0C0F, 0xFF3C424C, 0xFF1A1D23, 0xFF2C313A, 0xFF15181D, 0xFF0E0F12,
                0xFF0B0C0F, 0xFF4A4F59, 0xFF23262E);
        private static final Palette LIGHT = new Palette(0xFFD9DDE3, 0xFFBFC5CE, 0xFFFFFFFF, 0xFFDDE0E6, 0xFFEEF0F3, 0xFFEEF0F3, 0xFFCCD0D8, 0xFF8A919D, 0xFF5A626F, 0xFF6A717D, OverlayColors.EDGE,
                0xFFC3C8D1, 0xFFFFFFFF, 0xFFEBEDF1, 0xFFF5F6F8, 0xFFB4BAC5, 0xFFFFFFFF, 0xFFCFD4DC, 0xFFFFFFFF, 0xFFD6DAE1, 0xFF3A414D,
                0xFFAEB4BF, 0xFFFFFFFF, 0xFFD3D7DE);
    }

    private record Size(float width, float height) {
    }

    private final ControlMap map;
    private final Canvas g;
    private final float zoom;
    private final String font;
    private final boolean light;
    private final Palette palette;
    private final int background;
    private final int text;
    private final int muted;
    private final int accent;
    private final int corner;
    /** Pixels per unit of the canvas. */
    private final float scale;
    /** Where each control is, on the device and where it says what it does, for the mouse; by its place in the rows. */
    private final List<Area> areas = new ArrayList<>();
    private final List<Control> all;
    /** How wide the names in the list are. */
    private float names;

    private ControlMapRenderer(ControlMap map, Save save, Canvas canvas, float zoom, float scale) {
        this.map = map;
        all = map.rows().stream().flatMap(List::stream).toList();
        this.scale = scale;
        g = canvas;
        this.zoom = zoom;
        font = StringUtils.defaultIfBlank(save.getOverlayFontFamily(), "Segoe UI");
        // Much to read, so hardly see-through whatever is set for the overlay's bar.
        var colors = OverlayColors.ofControls(save);
        light = colors.light();
        palette = light ? Palette.LIGHT : Palette.DARK;
        background = Math.max(colors.background() >>> 24, 0xF0) << 24 | colors.background() & 0xFFFFFF;
        text = colors.text();
        muted = faded(text, 0.62f);
        accent = colors.bar() | 0xFF000000;
        corner = Math.clamp(save.getOverlayWindowCornerRounding(), 0, 40);
    }

    /**
     * The picture for a free part of the screen of {@code roomWidth} by {@code roomHeight} units, with {@code scale} pixels to each.
     *
     * @param part how large, of what it would be by itself; never more than fits
     */
    static OverlayPicture draw(ControlMap map, Save save, float part, float scale, int roomWidth, int roomHeight) {
        var zoom = Math.max(1, part);
        var size = measure(map, save, zoom);
        for (var i = 0; i < 5; i++) { // texts wrap differently at another zoom, so once is not always enough
            var fits = Math.min(MOST * roomWidth / size.width, MOST * roomHeight / size.height);
            if (fits >= 1) {
                break;
            }
            zoom *= fits;
            size = measure(map, save, zoom);
        }
        if (part < 1) { // of what fits, so that it is smaller on a small screen too
            zoom *= part;
            size = measure(map, save, zoom);
        }
        var canvas = SystemCanvas.create((int) Math.ceil(size.width), (int) Math.ceil(size.height), scale);
        try {
            var renderer = new ControlMapRenderer(map, save, canvas, zoom, scale);
            renderer.draw(size);
            return OverlayPicture.of(canvas, renderer.background & 0xFFFFFF, List.copyOf(renderer.areas));
        } catch (RuntimeException | Error e) {
            canvas.close();
            throw e;
        }
    }

    private static Size measure(ControlMap map, Save save, float zoom) {
        try (var probe = SystemCanvas.create(1, 1)) {
            return new ControlMapRenderer(map, save, probe, zoom, 0).draw(new Size(0, 0));
        }
    }

    private float z(float units) {
        return units * zoom;
    }

    /** This part of the picture, and {@code room} around it, belongs to the control. */
    private void area(Control control, float x, float y, float width, float height, float room, float corner) {
        for (var i = 0; i < all.size() && scale > 0; i++) {
            if (all.get(i) == control && !control.lines().isEmpty()) {
                areas.add(new Area(i, (x - room) * scale, (y - room) * scale, (width + 2 * room) * scale, (height + 2 * room) * scale, Math.min(corner, Math.min(width, height) / 2 + room) * scale));
                return;
            }
        }
    }

    /** The line from a control to what it does, in the color of its light. */
    private void lead(Control control, float x1, float y1, float x2, float y2) {
        line(x1, y1, x2, y2, lightOf(control));
        area(control, Math.min(x1, x2), Math.min(y1, y2), Math.abs(x2 - x1), Math.abs(y2 - y1), z(3), z(3));
    }

    private Size draw(Size size) {
        if (light) { // a thin line around it, for on a light window
            g.fillRoundRect(0, 0, size.width, size.height, z(corner), OverlayColors.EDGE);
            g.fillRoundRect(1, 1, size.width - 2, size.height - 2, Math.max(0, z(corner) - 2), background);
        } else {
            g.fillRoundRect(0, 0, size.width, size.height, z(corner), background);
        }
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

    /** The device with each control's actions where its line leads. */
    private Size device(float left, float top) {
        var controls = all;
        var design = map.design();
        if (design == null) {
            return row(controls, left, top);
        }
        return design.parts(PanelDesign.Kind.litSlider).isEmpty() ? knobs(design, controls, left, top) : pro(design, controls, left, top);
    }

    /**
     * A PCPanel Pro. The outer knobs have their actions beside them; the middle one's line goes up between the top two,
     * and the sliders' go down.
     */
    private Size pro(PanelDesign design, List<Control> controls, float left, float top) {
        var u = z(PRO);
        var knobs = design.parts(PanelDesign.Kind.litKnob);
        var sliders = design.parts(PanelDesign.Kind.litSlider);
        var side = z(TEXT_WIDTH + GUTTER);
        var x = left + side;
        var middle = controls.get(3);
        var above = middle.lines().isEmpty() ? 0 : texts(middle, 0, 0, Side.MIDDLE, z(TEXT_WIDTH + 60), false) + z(LEAD + 10);
        // beside the title there is room for it
        var y = Math.max(top, z(PAD) + above);
        var width = design.width() * u;
        var height = design.height() * u;
        chassis(x, y, width, height, CHASSIS_CORNER * u);

        if (!middle.lines().isEmpty()) {
            var at = x + knobs.get(3).rect().middleX() * u;
            lead(middle, at, y + (knobs.get(3).rect().y() - 4) * u, at, y - z(10));
            texts(middle, at - z(TEXT_WIDTH + 60) / 2, y - above, Side.MIDDLE, z(TEXT_WIDTH + 60), true);
        }
        beside(controls.get(0), knobs.get(0).rect(), controls.get(2), knobs.get(2).rect(), x, y, u, width, true);
        beside(controls.get(1), knobs.get(1).rect(), controls.get(4), knobs.get(4).rect(), x, y, u, width, false);
        for (var i = 0; i < knobs.size(); i++) {
            part(knobs.get(i), controls.get(i), x, y, u);
        }
        var below = 0f;
        var column = (sliders.get(1).rect().x() - sliders.get(0).rect().x()) * u;
        for (var i = 0; i < sliders.size(); i++) {
            var slider = controls.get(knobs.size() + i);
            var rect = sliders.get(i).rect();
            var at = x + rect.middleX() * u;
            if (!slider.lines().isEmpty()) {
                lead(slider, at, y + (rect.bottom() + 12) * u, at, y + height + z(10));
                below = Math.max(below, texts(slider, at - column / 2 + z(2), y + height + z(10 + LEAD), Side.MIDDLE, column - z(4), true));
            }
            part(sliders.get(i), slider, x, y, u);
        }
        var end = y + height + (below == 0 ? 0 : z(10 + LEAD) + below);
        if (map.logo() != null) {
            for (var logo : design.parts(PanelDesign.Kind.litLogo)) {
                logo(map.logo(), x + logo.rect().x() * u, y + logo.rect().y() * u, logo.rect().w() * u, logo.rect().h() * u, u);
            }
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
    private void beside(Control upper, PanelDesign.Rect upperAt, Control lower, PanelDesign.Rect lowerAt, float x, float y, float u, float deviceWidth, boolean left) {
        setFont(true, NAME);
        var firstLine = (g.ascent() + g.descent()) / 2f;
        var width = z(TEXT_WIDTH);
        var edge = left ? x - z(GUTTER) : x + deviceWidth + z(GUTTER);
        var lowerTop = y + lowerAt.middleY() * u - firstLine;
        var upperTop = y + upperAt.middleY() * u - firstLine;
        if (!lower.lines().isEmpty()) {
            upperTop = Math.min(upperTop, lowerTop - z(12) - texts(upper, 0, 0, Side.LEFT, width, false));
        }
        for (var i = 0; i < 2; i++) {
            var control = i == 0 ? upper : lower;
            var at = i == 0 ? upperAt : lowerAt;
            if (!control.lines().isEmpty()) {
                var from = x + (left ? at.x() - 4 : at.x() + at.w() + 4) * u;
                lead(control, from, y + at.middleY() * u, edge, y + at.middleY() * u);
                texts(control, left ? edge - z(LEAD) - width : edge + z(LEAD), i == 0 ? upperTop : lowerTop, left ? Side.RIGHT : Side.LEFT, width, true);
            }
        }
    }

    /** A PCPanel with only knobs, such as a Mini, with their actions below. */
    private Size knobs(PanelDesign design, List<Control> controls, float left, float top) {
        var u = z(MINI);
        var parts = design.parts(PanelDesign.Kind.litKnob);
        var height = design.height() * u;
        chassis(left, top, design.width() * u, height, CHASSIS_CORNER * u);
        var column = (parts.get(1).rect().x() - parts.get(0).rect().x()) * u;
        var highest = 0f;
        for (var i = 0; i < parts.size(); i++) {
            var part = parts.get(i);
            var under = part.labelRect() == null ? part.rect().bottom() : part.labelRect().bottom();
            highest = Math.max(highest, below(controls.get(i), left + part.rect().middleX() * u, top + (under + 3) * u, top + height, column));
            part(part, controls.get(i), left, top, u);
        }
        return new Size(design.width() * u, height + (highest == 0 ? 0 : z(10 + LEAD) + highest));
    }

    /** Controls next to each other, with their actions below. */
    private Size row(List<Control> row, float left, float top) {
        var u = z(1.4f);
        var sliders = row.stream().anyMatch(c -> c.kind() == Kind.SLIDER);
        var column = z(Math.clamp(1200 / Math.max(1, row.size()), 76, 160));
        var width = Math.max(z(440), column * row.size() + z(30));
        var height = z(sliders ? 270 : 170);
        chassis(left, top, width, height, CHASSIS_CORNER * u);
        var highest = 0f;
        for (var i = 0; i < row.size(); i++) {
            var control = row.get(i);
            var x = left + width / 2 + column * (i - (row.size() - 1) / 2f);
            var y = top + height / 2;
            var half = switch (control.kind()) {
                case KNOB -> (KNOB / 2 + 6 + LABEL_ROOM + 3) * u;
                case SLIDER -> (FADER / 2 + 12) * u;
                case BUTTON -> 18 * u;
            };
            highest = Math.max(highest, below(control, x, y + half, top + height, column));
            switch (control.kind()) {
                case KNOB -> knob(control, control.label(), x, y, KNOB * u, y + (KNOB / 2 + 6 + LABEL_ROOM / 2) * u, u);
                case SLIDER -> slider(control, control.label(), x, y - FADER / 2 * u, FADER * u, y - (FADER / 2 + 9 + LABEL_ROOM / 2) * u, u);
                case BUTTON -> button(control, x, y, u);
            }
        }
        return new Size(width, height + (highest == 0 ? 0 : z(10 + LEAD) + highest));
    }

    /** The line down from a control to what it does, under the device. How high that is. */
    private float below(Control control, float x, float from, float bottom, float column) {
        if (control.lines().isEmpty()) {
            return 0;
        }
        lead(control, x, from, x, bottom + z(10));
        return texts(control, x - column / 2 + z(5), bottom + z(10 + LEAD), Side.MIDDLE, column - z(10), true);
    }

    /** A knob or slider where the design has it, on a device whose top left is {@code x}, {@code y}. */
    private void part(PanelDesign.Part part, Control control, float x, float y, float u) {
        var rect = part.rect();
        var name = part.labelRect() == null ? "" : part.label();
        var nameY = part.labelRect() == null ? 0 : y + part.labelRect().middleY() * u;
        var middleX = x + rect.middleX() * u;
        if (part.kind() == PanelDesign.Kind.litSlider) {
            slider(control, name, middleX, y + rect.y() * u, rect.h() * u, nameY, u);
        } else {
            knob(control, name, middleX, y + rect.middleY() * u, rect.w() * u, nameY, u);
        }
    }

    private enum Side {
        LEFT, MIDDLE, RIGHT
    }

    /** What a control does: its name large, under it why its light has its color and how else it is used. How high that is. */
    private float texts(Control control, float x, float y, Side side, float width, boolean paint) {
        var at = y;
        var first = true;
        for (var line : control.lines()) {
            if (first && !line.how().isBlank()) { // small above the name, which needs the width
                setFont(false, MAIN);
                if (paint) {
                    string(line.how(), x + from(side, width - g.stringWidth(line.how())), at + g.ascent(), faded(text, 0.5f));
                }
                at += g.ascent() + g.descent();
            }
            var how = first || line.how().isBlank() ? "" : line.how() + "  ";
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
        if (paint) {
            area(control, x, y, width, at - y, z(2), z(6));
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
        var color = screenColor(state.color());
        var middle = y + (g.ascent() + g.descent()) / 2f;
        circle(x + z(4.5f), middle, z(9) + 2, palette.edge);
        circle(x + z(4.5f), middle, z(9), color == null ? muted : color);
        string(state.text(), x + z(14), y + g.ascent(), text);
    }

    /** What a screen shows for a light of this color, as the UI does (ledScreenColor); null for one that is off. */
    @Nullable
    private static Integer screenColor(@Nullable String light) {
        var color = OverlayRenderer.parseColor(light);
        if (color == null) {
            return null;
        }
        var shown = 0xFF;
        for (var shift = 16; shift >= 0; shift -= 8) {
            var part = (color >> shift & 0xFF) / 255.0;
            shown = shown << 8 | (int) Math.round(255 * (part <= 0.0031308 ? 12.92 * part : 1.055 * Math.pow(part, 1 / 2.4) - 0.055));
        }
        var bright = 0.299 * (shown >> 16 & 0xFF) + 0.587 * (shown >> 8 & 0xFF) + 0.114 * (shown & 0xFF);
        return bright < 8 ? null : (Integer) shown;
    }

    /** The color of a control's light for a line or a name, which has to be readable on what it is on. */
    private int lightOf(Control control) {
        var color = screenColor(control.color());
        return color == null ? palette.dim : readable(color);
    }

    private int readable(int color) {
        return light ? Shades.noLighter(color, 0.55) : color;
    }

    private void chassis(float x, float y, float width, float height, float corner) {
        g.fillRoundRect(x - z(1), y - z(1), width + z(2), height + z(2), 2 * corner + z(2), palette.caseEdge);
        g.fillRoundRect(x, y, width, height, 2 * corner, x, y, palette.caseTop, x, y + height, palette.caseBottom);
    }

    private void knob(Control control, String name, float middleX, float middleY, float size, float nameY, float u) {
        area(control, middleX - size / 2, middleY - size / 2, size, size, 9 * u, size);
        if (!name.isEmpty()) {
            area(control, middleX - size / 2, nameY - 6 * u, size, 12 * u, 0, 4 * u);
        }
        var lamp = screenColor(control.color());
        if (lamp != null) {
            for (var glow = 10; glow > 0; glow--) {
                circle(middleX, middleY, size + 2 * glow * u, faded(lamp, 0.02f));
            }
        }
        if (lamp != null) {
            circle(middleX, middleY, size + 2 * u, palette.edge);
        }
        circle(middleX, middleY, size, lamp == null ? palette.unlit : lamp);
        if (lamp != null) {
            circle(middleX, middleY, size - 4 * u, palette.edge);
        }
        circle(middleX, middleY, size - 6 * u, palette.around);
        var cap = size * 0.68f;
        circle(middleX, middleY, cap, palette.capEdge);
        cap -= 2 * u;
        for (var step = 0; step < 16; step++) { // lit from its top left
            var part = step / 16f;
            circle(middleX - cap * 0.12f * part, middleY - cap * 0.2f * part, cap * (1 - part * 0.95f), mixed(lamp == null ? palette.off : palette.cap, lamp == null ? palette.offLit : palette.capLit, part));
        }
        var angle = Math.toRadians(-135 + Math.max(0, control.level()) * 270.0);
        var x = (float) Math.sin(angle);
        var y = -(float) Math.cos(angle);
        var outer = cap / 2 - 4 * u;
        var inner = outer - cap * 0.36f;
        line(middleX + x * inner, middleY + y * inner, middleX + x * outer, middleY + y * outer, 3 * u, palette.pointer);
        label(name, middleX, nameY, u, palette.print);
    }

    /** A slider under its name, lit from the bottom up to where it stands. */
    private void slider(Control control, String name, float middleX, float top, float height, float nameY, float u) {
        var lamp = screenColor(control.color());
        area(control, middleX - 18 * u, top - 10 * u, 36 * u, height + 20 * u, 0, 10 * u);
        area(control, middleX - 18 * u, nameY - 6 * u, 36 * u, 12 * u, 0, 4 * u);
        var none = control.color() == null && control.segments().isEmpty() && map.logo() == null;
        var main = lamp != null ? lamp : none ? NO_LIGHT : palette.unlit;
        label(name, middleX, nameY, u, lamp == null ? palette.faint : readable(lamp));
        var track = 8 * u;
        var left = middleX - track / 2;
        g.fillRoundRect(left, top, track, height, track, palette.trackEdge);
        g.fillRoundRect(left + u, top + u, track - 2 * u, height - 2 * u, track, palette.track);
        var level = Math.max(0, control.level());
        var fill = height * level;
        var bottom = top + height;
        var colors = StreamEx.of(control.segments()).map(c -> Objects.requireNonNullElse(screenColor(c), palette.unlit)).toList();
        if (light && fill > 0) {
            g.fillRoundRect(left - u, bottom - fill, track + 2 * u, fill + u, track + 2 * u, palette.edge);
        }
        if (StreamEx.of(colors).distinct().count() > 1) {
            var piece = fill / (colors.size() - 1);
            for (var i = 0; i < colors.size() - 1 && piece > 0; i++) {
                g.clip(left, bottom - (i + 1) * piece, track, piece);
                g.fillRoundRect(left, bottom - fill, track, fill, track, left, bottom - (i + 1) * piece, colors.get(i + 1), left, bottom - i * piece, colors.get(i));
            }
            g.resetClip();
        } else if (fill > 0) {
            g.fillRoundRect(left, bottom - fill, track, fill, track, left, bottom - fill, main, left, bottom, mixed(palette.track, main, 0.53f));
        }
        var thumb = bottom - fill - 9 * u;
        g.fillRoundRect(middleX - 16 * u, thumb - u, 32 * u, 20 * u, 10 * u, palette.thumbEdge);
        g.fillRoundRect(middleX - 15 * u, thumb, 30 * u, 18 * u, 8 * u, middleX, thumb, palette.thumbTop, middleX, thumb + 18 * u, palette.thumbBottom);
    }

    private void button(Control control, float middleX, float middleY, float u) {
        setFont(false, Math.round(LABEL * u / zoom));
        var width = Math.max(44 * u, g.stringWidth(control.label()) + 20 * u);
        area(control, middleX - width / 2, middleY - 14 * u, width, 28 * u, 2 * u, 9 * u);
        g.fillRoundRect(middleX - width / 2, middleY - 14 * u, width, 28 * u, 14 * u, palette.unlit);
        g.fillRoundRect(middleX - width / 2 + u, middleY - 13 * u, width - 2 * u, 26 * u, 12 * u, palette.raised);
        centered(control.label(), middleX, middleY, width, palette.print);
    }

    private void logo(Logo logo, float x, float top, float width, float height, float u) {
        var lamp = screenColor(logo.color());
        var middleX = x + width / 2;
        g.fillRoundRect(x, top, width, height, 20 * u, lamp == null ? palette.line : mixed(lamp, palette.panel, 0.6f));
        g.fillRoundRect(x + u, top + u, width - 2 * u, height - 2 * u, 18 * u, lamp == null ? palette.panel : mixed(lamp, palette.panel, 0.88f));
        setFont(true, Math.round(15 * u / zoom));
        centered("P C", middleX, top + 19 * u, 58 * u, lamp == null ? palette.faint : readable(lamp));
        setFont(true, Math.round(8.5f * u / zoom));
        centered("Panel", middleX, top + 31 * u, 58 * u, lamp == null ? palette.faint : readable(lamp));
    }

    private void label(String name, float middleX, float middleY, float u, int color) {
        setFont(false, Math.round(LABEL * u / zoom));
        centered(name, middleX, middleY, 80 * u, color);
    }

    /** {@code part} of the second color in the first. */
    private static int mixed(int color, int into, float part) {
        var result = 0xFF;
        for (var shift = 16; shift >= 0; shift -= 8) {
            result = result << 8 | Math.round((color >> shift & 0xFF) * (1 - part) + (into >> shift & 0xFF) * part);
        }
        return result;
    }

    // ── a device drawn from a template ───────────────────────────────────────

    /** The device as the UI draws it, those of its controls that do something outlined, and a list that goes by what is on them. */
    private Size picture(DeviceLayout layout, float left, float top) {
        var controls = all;
        var wide = layout.width() > layout.height() * 1.4;
        var unit = (float) Math.min((wide ? 1100 : 640) / layout.width(), (wide ? 380 : 740) / layout.height());
        var width = z((float) layout.width() * unit);
        var height = z((float) layout.height() * unit);
        device(layout, controls, left, top, z(unit));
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
            var tall = entry(control, x, y, true);
            area(control, x, y, entryWidth(control), tall - z(5), z(1), z(6));
            if (!hasIcon(control.position()) && !isNamed(control.position())) {
                area(control, x, y + z(10) - z(MARK) / 2, z(30), z(MARK), 0, 0);
            }
            y += tall;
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
        return (float) controls.stream().mapToDouble(this::markWidth).max().orElse(0) + z(12);
    }

    private float markWidth(Control control) {
        if (hasIcon(control.position())) {
            return z(30);
        }
        return isNamed(control.position()) ? Math.min(z(130), g.stringWidth(control.label())) + z(14) : z(MARK);
    }

    /** The control as the device has it: with its icon, or its name, or else what it looks like. */
    private void mark(Control control, float x, float y) {
        var item = control.position();
        var high = z(20);
        if (hasIcon(item)) {
            var side = Math.round(z(14));
            box(x, y, z(30), high, accent, palette.button);
            if (scale > 0) {
                g.drawImage(TemplatePicture.icon(item.icon(), Math.round(side * scale), text), Math.round(x + (z(30) - side) / 2), Math.round(y + (high - side) / 2), side, side);
            }
        } else if (isNamed(item)) {
            var name = cut(control.label(), z(130));
            box(x, y, g.stringWidth(name) + z(14), high, accent, palette.button);
            string(name, x + z(7), y + high / 2 + (g.ascent() - g.descent()) / 2f, text);
        } else if (scale > 0) {
            StreamEx.of(map.template().controls()).findFirst(c -> c.id().equals(item.controlId())).ifPresent(c -> {
                var image = TemplatePicture.control(c, Math.round(z(MARK) * scale), accent, light);
                var width = image.width() / scale;
                var height = image.height() / scale;
                g.drawImage(image, Math.round(x + (z(30) - width) / 2), Math.round(y + (high - height) / 2), Math.round(width), Math.round(height));
            });
        }
    }

    private static boolean hasIcon(DeviceLayout.Item item) {
        return isButton(item) && !item.hideLabel() && item.icon() != null && TemplatePicture.hasIcon(item.icon());
    }

    /** Whether the picture has the control's name on it. */
    private static boolean isNamed(DeviceLayout.Item item) {
        return isButton(item) && !item.hideLabel() && item.h() >= 4 && item.w() >= 8;
    }

    private static boolean isButton(DeviceLayout.Item item) {
        return switch (item.kind()) {
            case "button", "touch", "pad" -> true;
            default -> false;
        };
    }

    private float entry(Control control, float x, float y, boolean paint) {
        setFont(true, SMALL);
        if (paint) {
            mark(control, x, y);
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
        return Math.max(at - y, z(hasIcon(control.position()) || isNamed(control.position()) ? 21 : MARK)) + z(5);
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

    private void device(DeviceLayout layout, List<Control> controls, float left, float top, float unit) {
        var width = (float) layout.width() * unit;
        var height = (float) layout.height() * unit;
        chassis(left, top, width, height, z(10));
        if (scale > 0) {
            for (var control : controls) {
                var at = control.position();
                area(control, left + (float) at.x() * unit, top + (float) at.y() * unit, (float) at.w() * unit, (float) at.h() * unit, z(4), z(8));
            }
            var levels = new HashMap<String, Double>();
            controls.stream().filter(c -> c.level() >= 0).forEach(c -> levels.put(c.position().controlId(), (double) c.level()));
            var look = new TemplatePicture.Look(ids(controls), ids(controls.stream().filter(c -> c.state() != null).toList()), levels, accent, light);
            var function = layout.functions().isEmpty() ? "normal" : layout.functions().getFirst().id();
            g.drawImage(TemplatePicture.of(map.template(), function, unit * scale, look), Math.round(left), Math.round(top), Math.round(width), Math.round(height));
        }
    }

    private static Set<String> ids(List<Control> controls) {
        return StreamEx.of(controls).map(c -> c.position().controlId()).toSet();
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
