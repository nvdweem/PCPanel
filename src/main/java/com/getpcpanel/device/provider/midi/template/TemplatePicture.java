package com.getpcpanel.device.provider.midi.template;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.Decoration;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.DecorationKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.Painter;
import com.getpcpanel.util.image.Painter.Box;
import com.getpcpanel.util.image.PngDecoder;
import com.getpcpanel.util.image.PngEncoder;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * A picture of a MIDI template, for an agent to see what it lays out and for the overlay to show what its controls do: the same places, sizes, colors, texts and icons as
 * the UI draws it with ({@code template-device.component.ts}, whose sizes these are), with every fader and knob halfway
 * unless a {@link Look} tells otherwise.
 * The letters and icons come from {@code agent/picture/glyphs.png}, which {@code tools/generate-agent-glyphs.py} makes.
 */
public final class TemplatePicture {
    /** The longest side in pixels: as large as models look at without shrinking it. */
    private static final int LONGEST = 1200;
    private static final int MAX_SCALE = 8;
    /** Pixels per layout unit the UI lays its drawing out at; its sizes in pixels are at that scale. */
    private static final double BASE = 3;
    private static final String FOLDER = "/agent/picture/";
    private static final int DEFAULT_RING = 11;
    private static final int DEFAULT_SEGMENTS = 8;

    private static final int CHASSIS = 0xFF0F1115;
    private static final int RAISED = 0xFF1E2128;
    private static final int LINE = 0xFF343944;
    private static final int TEXT = 0xFF8A909B;
    private static final int MARK = 0xFFFFB020;

    private static final class Glyphs {
        static final Glyphs ALL = new Glyphs();
        final ArgbImage sheet;
        final JsonNode index;

        private Glyphs() {
            try (InputStream png = TemplatePicture.class.getResourceAsStream(FOLDER + "glyphs.png");
                    InputStream json = TemplatePicture.class.getResourceAsStream(FOLDER + "glyphs.json")) {
                sheet = PngDecoder.decode(png.readAllBytes());
                index = JsonMapper.builderWithJackson2Defaults().build().readTree(json);
            } catch (IOException | JacksonException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private final Glyphs glyphs = Glyphs.ALL;
    private final Painter painter;
    private final double scale;
    @Nullable private final Look look;
    /** Where the one control drawn goes; null for the whole device. */
    @Nullable private Box only;

    /**
     * How the controls of a device in use are, by their ids.
     *
     * @param used   those that do something: outlined in {@code accent}
     * @param lit    those whose light is on
     * @param levels where dials and faders stand (0..1), for those it is known of
     */
    public record Look(Set<String> used, Set<String> lit, Map<String, Double> levels, int accent) {
    }

    private TemplatePicture(ArgbImage image, double scale, @Nullable Look look) {
        this.look = look;
        painter = new Painter(image);
        this.scale = scale;
    }

    /** Whether the UI has an icon of this name for a control. */
    public static boolean hasIcon(String name) {
        return Glyphs.ALL.index.path("icons").has(name);
    }

    public static List<String> icons() {
        return Glyphs.ALL.index.path("icons").properties().stream().map(Map.Entry::getKey).toList();
    }

    /**
     * The template as a PNG, with the controls of {@code function} (and those of every function). {@code ids} writes each
     * control's id on it.
     */
    public static byte[] png(MidiTemplate template, String function, boolean ids) {
        var layout = template.layout();
        var scale = Math.min(MAX_SCALE, LONGEST / Math.max(layout.width(), layout.height()));
        var image = new ArgbImage(Math.max(1, (int) Math.round(layout.width() * scale)), Math.max(1, (int) Math.round(layout.height() * scale)));
        Arrays.fill(image.argb(), CHASSIS);
        var picture = new TemplatePicture(image, scale, null);
        var shown = picture.draw(template, function);
        if (ids) {
            shown.forEach(picture::id);
        }
        return PngEncoder.encode(image);
    }

    /** The template of a device in use, on nothing, with {@code scale} pixels to a layout unit. */
    public static ArgbImage of(MidiTemplate template, String function, double scale, Look look) {
        var layout = template.layout();
        var image = new ArgbImage(Math.max(1, (int) Math.round(layout.width() * scale)), Math.max(1, (int) Math.round(layout.height() * scale)));
        new TemplatePicture(image, scale, look).draw(template, function);
        return image;
    }

    /** One of the {@link #icons()}, {@code side} pixels wide. */
    public static ArgbImage icon(String name, int side, int color) {
        var image = new ArgbImage(side, side);
        new TemplatePicture(image, 1, null).glyph("icons", name, Box.at(0, 0, side, side, 0), color);
        return image;
    }

    private List<TemplateControl> draw(MidiTemplate template, String function) {
        template.layout().decorations().forEach(this::decoration);
        var shown = template.controls().stream().filter(c -> c.worksIn() == null || c.worksIn().equals(function)).toList();
        shown.forEach(c -> control(c, c.switchesTo() != null && c.switchesTo().equals(function)));
        return shown;
    }

    private boolean isUsed(TemplateControl c) {
        return look != null && look.used().contains(c.id());
    }

    private int edge(TemplateControl c, int otherwise) {
        return isUsed(c) ? look.accent() : otherwise;
    }

    /** How thick the outline of a control is. */
    private double edge(TemplateControl c) {
        return px(isUsed(c) ? 1.5 : 1);
    }

    private double level(TemplateControl c) {
        return look == null ? 0.5 : look.levels().getOrDefault(c.id(), 0.5);
    }

    /**
     * One control by itself, without a name on it, for telling which one is meant: at most {@code side} pixels high and wide.
     * Of a long one, such as a fader, it is the middle.
     */
    public static ArgbImage control(TemplateControl control, int side, int accent) {
        var round = switch (control.kind()) {
            case knob, encoder, wheel -> true;
            default -> false;
        };
        var least = Math.min(control.rect().w(), control.rect().h());
        var w = round ? least : control.rect().w();
        var h = round ? least : control.rect().h();
        var scale = Math.max(side / Math.max(w, h), side / 3.0 / least);
        var image = new ArgbImage((int) Math.clamp(Math.round(w * scale) + 2, 1, side), (int) Math.clamp(Math.round(h * scale) + 2, 1, side));
        var picture = new TemplatePicture(image, scale, new Look(Set.of(control.id()), Set.of(), Map.of(), accent));
        picture.only = new Box(image.width() / 2.0, image.height() / 2.0, w * scale, h * scale, 0);
        picture.control(control, false);
        return image;
    }

    private Box box(Rect r) {
        if (only != null) {
            return only;
        }
        return Box.at(r.x() * scale, r.y() * scale, r.w() * scale, r.h() * scale, r.rotation() == null ? 0 : r.rotation());
    }

    /** What is {@code size} pixels in the UI's drawing. */
    private double px(double size) {
        return size * scale / BASE;
    }

    private void decoration(Decoration d) {
        var box = box(d.rect());
        if (d.kind() == DecorationKind.text) {
            var size = (d.size() == null ? d.rect().h() * 0.8 : d.size()) * scale;
            text("sans", d.text(), box, size, 0.03, color(d.color(), TEXT), d.align());
            return;
        }
        var image = picture(d.image());
        if (image == null && look != null) {
            return;
        }
        if (image == null) { // of a kind that isn't read here: where it is, and that it is one
            painter.fill(box, 0, RAISED);
            painter.stroke(box, 0, px(1), LINE);
            text("sans", "picture", box, Math.min(box.height() * 0.5, box.width() / 4), 0, TEXT, null);
            return;
        }
        var fit = Math.min(box.width() / image.width(), box.height() / image.height());
        painter.picture(box.inside(0, 0, image.width() * fit, image.height() * fit), image, 0, 0, image.width(), image.height(), null);
    }

    @Nullable
    private static ArgbImage picture(@Nullable String url) {
        var prefix = "data:image/png;base64,";
        return url == null || !url.startsWith(prefix) ? null : PngDecoder.decode(Base64.getDecoder().decode(url.substring(prefix.length())));
    }

    private void control(TemplateControl c, boolean pressed) {
        var box = box(c.rect());
        switch (c.kind()) {
            case fader -> fader(c, box);
            case knob, encoder -> knob(c, box);
            case wheel -> {
                var side = Math.min(box.width(), box.height());
                painter.fill(box.inside(0, 0, side, side), side, 0xFF20232A);
                painter.stroke(box.inside(0, 0, side, side), side, edge(c), edge(c, LINE));
                painter.fill(box.inside(side * 0.2, -side * 0.25, side * 0.14, side * 0.14), side, 0xFF0C0D11);
            }
            case display -> screen(box, color(c.buttonColor(), 0xFF0A1A12));
            case segmentDisplay -> screen(box, color(c.buttonColor(), 0xFF160C08));
            case led -> {
                var side = Math.min(box.width(), box.height()) * 0.6;
                painter.fill(box.inside(0, 0, side, side), side, color(c.lightColor(), 0xFF2A2E37));
            }
            case meter -> meter(box, c.segments() == null ? DEFAULT_SEGMENTS : c.segments());
            case button, touch, pad -> button(c, box, pressed);
        }
    }

    private void fader(TemplateControl c, Box box) {
        var upright = box.height() >= box.width();
        var length = Math.max(box.width(), box.height());
        var across = Math.min(box.width(), box.height());
        painter.fill(upright ? box.inside(0, 0, across * 0.22, length) : box.inside(0, 0, length, across * 0.22), across, 0xFF08090C);
        var along = Math.min(length, across * 1.4);
        var at = (level(c) - 0.5) * (length - along);
        var cap = upright ? box.inside(0, -at, across * 0.9, along) : box.inside(at, 0, along, across * 0.9);
        painter.fill(cap, px(3), 0xFF3A3F4A);
        painter.stroke(cap, px(3), edge(c), edge(c, 0xFF5A606D));
        painter.fill(upright ? box.inside(0, -at, across * 0.9, px(1.5)) : box.inside(at, 0, px(1.5), across * 0.9), 0, 0xFFE8EAED);
    }

    private void knob(TemplateControl c, Box box) {
        var side = Math.min(box.width(), box.height());
        var ring = MidiTemplateCodec.showsLevel(c);
        var size = side;
        if (ring) {
            size = side * 0.62;
            var count = c.ringLeds() == null ? DEFAULT_RING : c.ringLeds();
            var led = Math.min(4.2, 44 * Math.toRadians(270.0 / (count - 1)) * 0.38) * side / 50;
            for (var i = 0; i < count; i++) {
                var angle = Math.toRadians(-135 + i * 270.0 / (count - 1));
                painter.fill(box.inside(0.44 * side * Math.sin(angle), -0.44 * side * Math.cos(angle), led, led), led, (look == null ? i <= count / 2 : i < Math.round(count * look.levels().getOrDefault(c.id(), 0.0))) ? 0xFFFF6A3D : 0xFF2A2E37);
            }
        }
        painter.fill(box.inside(0, 0, size, size), size, 0xFF23262E);
        painter.stroke(box.inside(0, 0, size, size), size, edge(c), edge(c, 0xFF434956));
        var turn = -135 + 270 * level(c);
        var pointer = box.inside(size * 0.3 * Math.sin(Math.toRadians(turn)), -size * 0.3 * Math.cos(Math.toRadians(turn)), Math.max(1.5, size * 0.06), size * 0.26);
        painter.fill(new Box(pointer.cx(), pointer.cy(), pointer.width(), pointer.height(), pointer.angle() + turn), size, 0xFFE8EAED);
    }

    private void screen(Box box, int fill) {
        painter.fill(box, px(4), fill);
        painter.stroke(box, px(4), px(1), mixed(fill, 0xFFFFFFFF, 0.9));
    }

    /** With half its segments lit: green, then amber, then red at the top. */
    private void meter(Box box, int count) {
        var upright = box.height() >= box.width();
        var step = (upright ? box.height() : box.width()) / count;
        var length = Math.max(1, step - px(1));
        for (var i = 0; i < count; i++) {
            var at = step * (i + 0.5) - step * count / 2;
            var color = look != null || i >= (count + 1) / 2 ? 0xFF23272F : i == count - 1 ? 0xFFFF5A5A : i >= count - 3 ? 0xFFFFB020 : 0xFF5BD17A;
            painter.fill(upright ? box.inside(0, -at, box.width(), length) : box.inside(at, 0, length, box.height()), px(1), color);
        }
    }

    private void button(TemplateControl c, Box box, boolean pressed) {
        var own = c.buttonColor() == null ? null : (Integer) color(c.buttonColor(), RAISED);
        var lit = look != null && look.lit().contains(c.id());
        painter.fill(box, px(6), lit ? mixed(color(c.lightColor(), MARK), RAISED, 0.3) : pressed ? 0xFF0A0B0E : own == null ? RAISED : mixed(own, RAISED, 0.14));
        painter.stroke(box, px(6), edge(c), edge(c, own == null ? LINE : mixed(own, LINE, 0.5)));
        if (only != null || Boolean.TRUE.equals(c.hideLabel())) {
            return;
        }
        var ink = pressed || isUsed(c) ? 0xFFE8EAED : own == null ? TEXT : mixed(own, 0xFFFFFFFF, 0.75);
        if (c.icon() != null && hasIcon(c.icon())) {
            var side = Math.max(px(8), Math.min(box.height(), box.width()) * 0.6);
            glyph("icons", c.icon(), box.inside(0, 0, side, side), ink);
            return;
        }
        var label = c.displayLabel();
        if (box.height() >= px(12)) {
            var size = Math.max(px(6), Math.min(px(12), Math.min(box.height() * 0.5, (box.width() - px(8)) / (label.length() * 0.66))));
            text("mono", label, box, size, 0.03, ink, null);
        }
    }

    private void id(TemplateControl c) {
        var box = box(c.rect());
        var size = Math.clamp(box.width() / (c.id().length() * 0.6), 9, 15);
        var plate = new Box(box.cx(), box.cy(), width("mono", c.id(), size, 0) + 4, size * 1.2, 0);
        painter.fill(plate, 3, 0xD9000000);
        text("mono", c.id(), plate, size, 0, MARK, null);
    }

    private double width(String font, String text, double size, double spacing) {
        return text.codePoints().mapToDouble(ch -> advance(font, Character.toString(ch)) + spacing).sum() * size;
    }

    private double advance(String font, String ch) {
        return glyphs.index.path("advances").path(font).path(ch).asDouble(0.6);
    }

    /** One line of text in the box's middle, cut off where it no longer fits, as the UI does. */
    private void text(String font, String text, Box box, double size, double spacing, int color, @Nullable String align) {
        var line = text;
        while (line.length() > 1 && width(font, line, size, spacing) > box.width() + size * 0.1) {
            line = line.substring(0, line.offsetByCodePoints(line.length(), -1));
        }
        var room = box.width() - width(font, line, size, spacing);
        var x = -box.width() / 2 + ("start".equals(align) ? 0 : "end".equals(align) ? room : room / 2);
        var cell = glyphs.index.path("cell").asDouble(0) / glyphs.index.path("size").asDouble(0) * size;
        for (var ch : line.codePoints().mapToObj(Character::toString).toList()) {
            // a letter stands 4 pixels into its cell of 40, on a line 32 below the top; capitals are about 22 high
            glyph(font, ch, box.inside(x + cell * 0.4, -cell * 0.025, cell, cell), color);
            x += (advance(font, ch) + spacing) * size;
        }
    }

    private void glyph(String group, String name, Box box, int color) {
        var at = glyphs.index.path(group).path(name).asInt(-1);
        if (at < 0) {
            if (!name.isBlank()) { // a character the pictures have no letter for
                painter.stroke(box.inside(-box.width() * 0.15, 0, box.width() * 0.4, box.height() * 0.5), 0, 1, color);
            }
            return;
        }
        var cell = glyphs.index.path("cell").asInt(0);
        var columns = glyphs.sheet.width() / cell;
        painter.picture(box, glyphs.sheet, at % columns * cell, at / columns * cell, cell, cell, color);
    }

    private static int color(@Nullable String hex, int otherwise) {
        return hex == null ? otherwise : 0xFF000000 | Integer.parseInt(hex.substring(1), 16);
    }

    /** {@code part} of one color in another. */
    private static int mixed(int color, int into, double part) {
        var result = 0xFF;
        for (var shift = 16; shift >= 0; shift -= 8) {
            result = result << 8 | (int) Math.round((color >> shift & 0xFF) * part + (into >> shift & 0xFF) * (1 - part));
        }
        return result;
    }
}
