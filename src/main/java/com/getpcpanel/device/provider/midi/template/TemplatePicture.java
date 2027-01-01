package com.getpcpanel.device.provider.midi.template;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.feedback.ControlFace;
import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Decoration;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.DecorationKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.Painter;
import com.getpcpanel.util.image.Painter.Box;
import com.getpcpanel.util.image.PngDecoder;
import com.getpcpanel.util.image.PngEncoder;
import com.getpcpanel.util.image.Shades;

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

    private static final int MARK = 0xFFFFB020;
    /** The height of a display's line, in the size of its letters. */
    private static final double LINE = 1.15;
    /** A digit of a 7-segment display with its decimal point, and its bars (x, y, width, height): a, the top one, to g, the middle one. */
    private static final double DIGIT_WIDTH = 72;
    private static final double DIGIT_HEIGHT = 100;
    private static final double[][] BARS = { { 13, 8, 38, 8 }, { 54, 13, 8, 34 }, { 54, 53, 8, 34 }, { 13, 88, 38, 8 }, { 8, 53, 8, 34 }, { 8, 13, 8, 34 }, { 13, 48, 38, 8 } };

    /** What a lit light shows without a color of its own, and what fills a fader up to its cap. */
    private static final int AMBER = MARK;
    private static final int RING_LIT = 0xFFFF6A3D;
    private static final int CLEAR = 0;
    /** How far a glow or a fader's cap reaches out of a control, in the UI's pixels. */
    private static final double REACH = 24;
    /** A fader's cap, in the UI's pixels: the same on every fader. */
    private static final double CAP_ACROSS = 30;
    private static final double CAP_ALONG = 18;

    /**
     * The colors of a device in dark and in light, as the UI has them ({@code styles.scss} and the components that draw a control).
     *
     * @param top       of the case, which runs to {@code bottom}
     * @param line      around a button and a knob
     * @param print     what is printed on it
     * @param strong    the name of a control in use, and of a pressed one
     * @param onLight   the name on a lit one
     * @param unlit     a light that is off
     * @param edge      around a light, for a white or yellow one to show on a light case
     * @param capTop    of a fader's cap
     * @param knob      a knob's cap from the lit side, to {@code knobFar}
     */
    private record Palette(int top, int bottom, int frame, int raised, int line, int print, int strong, int onLight, int unlit, int edge, int touch, int wheel, int wheelFar, int dimple,
                           int screen, int digits, int screenEdge, int track, int trackEdge, int capTop, int capBottom, int capEdge, int capUpper, int capLower, int capShadow,
                           int knob, int knobFar, int knobEdge, int knobShadow, int pointer, int segment, int pressed, int pressedShadow, int screenInk, int digitInk) {
        private static final Palette DARK = new Palette(0xFF121419, 0xFF0C0D11, 0xFF23262E, 0xFF1B1E24, 0xFF2A2E37, 0xFF8A909B, 0xFFE8EAED, 0xFFFFFFFF, 0xFF2A2E37, CLEAR, 0x0AFFFFFF,
                0xFF2A2E37, 0xFF15171C, 0xFF0C0D11, 0xFF0A1A12, 0xFF160C08, 0xFFFFFFFF, 0xFF0B0C0F, 0xFF23262E, 0xFF4A4F59, 0xFF23262E, 0xFF3A3F4B, 0xFF5A606B, 0xFF0C0D10, 0x99000000,
                0xFF2C313A, 0xFF15181D, 0xFF0B0C0F, 0xA6000000, 0xFF0E0F12, 0xFF23272F, 0xFF0A0B0E, 0xE6000000, 0xFFB9F5D0, 0xFFFF5A3D);
        private static final Palette LIGHT = new Palette(0xFFFFFFFF, 0xFFEBEDF1, 0xFFDDE0E6, 0xFFEEF0F3, 0xFFCCD0D8, 0xFF5A626F, 0xFF15181E, 0xFF15181E, 0xFFC3C8D1, 0x4D0F141E, 0x0A0F141E,
                0xFFFFFFFF, 0xFFD3D7DE, 0xFFAEB5C0, 0xFFD3E8DB, 0xFFF6E4DE, 0xFF000000, 0xFFD9DDE3, 0xFFBFC5CE, 0xFFFFFFFF, 0xFFD3D7DE, 0xFFAEB4BF, 0xFFFFFFFF, 0xFF9CA3AF, 0x470F141E,
                0xFFFFFFFF, 0xFFD6DAE1, 0xFFB4BAC5, 0x1F0F141E, 0xFF3A414D, 0xFFCDD2DA, 0xFFCDD2DA, 0x4D0F141E, 0xFF174D30, 0xFFB8290F);

        static Palette of(boolean light) {
            return light ? LIGHT : DARK;
        }
    }

    /**
     * The case of a device: its color runs from {@code top} to {@code bottom}, with an edge around it.
     *
     * @param padding around the controls, and {@code corner} the radius of its corners, both in units of the layout
     */
    public record Case(int top, int bottom, int edge, int print, double padding, double corner) {
        public static Case of(boolean light) {
            var palette = Palette.of(light);
            return new Case(palette.top, palette.bottom, palette.frame, palette.print, 10 / BASE, 20 / BASE);
        }

        /** Its color at {@code part} (0..1) of its height. */
        public int at(double part) {
            return mixed(bottom, top, Math.clamp(part, 0, 1));
        }
    }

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
    @Nullable private Look look;
    private final Palette palette;
    /** The pictures printed on the device, by their address; an empty one is of a kind that isn't read here. */
    private final Map<String, Optional<ArgbImage>> pictures = new HashMap<>();
    /** Pixels around the layout. */
    private final int margin;
    /** Where the one control drawn goes; null for the whole device. */
    @Nullable private Box only;

    /**
     * How the controls of a device in use are, by their ids.
     *
     * @param used   those that do something: outlined in {@code accent}
     * @param lit    those whose light is on
     * @param levels where dials and faders stand (0..1), for those it is known of
     * @param light  drawn as in the UI's light theme
     * @param shows  what its rings, meters and displays show; null draws them dark
     */
    public record Look(Set<String> used, Set<String> lit, Map<String, Double> levels, int accent, boolean light, @Nullable Shows shows) {
        public Look(Set<String> used, Set<String> lit, Map<String, Double> levels, int accent, boolean light) {
            this(used, lit, levels, accent, light, null);
        }

        /** All that makes a control look as it does, to tell whether it has to be drawn again. */
        private List<Object> of(String id) {
            return Arrays.asList(used.contains(id), lit.contains(id), levels.get(id), shows == null ? null : shows.outputs.get(id),
                    shows == null ? null : shows.texts.get(id), shows == null ? null : shows.turns.get(id), shows != null && shows.held.contains(id),
                    shows == null ? null : shows.faces.get(id));
        }
    }

    /**
     * What the outputs of a device show, by the ids of its controls.
     *
     * @param outputs rings and meters, 0–255
     * @param texts   displays
     * @param turns   how far a control without ends has turned, in degrees
     * @param held    controls in the user's hand
     * @param faces   what buttons have on them in place of what the template gives them
     */
    public record Shows(Map<String, Integer> outputs, Map<String, ShownText> texts, Map<String, Double> turns, Set<String> held,
                        Map<String, ControlFace> faces) {
        public Shows(Map<String, Integer> outputs, Map<String, ShownText> texts, Map<String, Double> turns, Set<String> held) {
            this(outputs, texts, turns, held, Map.of());
        }
    }

    /** A part of a picture, in pixels. */
    public record Part(int x, int y, int width, int height) {
        private Part with(Part other) {
            var left = Math.min(x, other.x);
            var top = Math.min(y, other.y);
            return new Part(left, top, Math.max(x + width, other.x + other.width) - left, Math.max(y + height, other.y + other.height) - top);
        }

        private boolean touches(Part other) {
            return x < other.x + other.width && other.x < x + width && y < other.y + other.height && other.y < y + height;
        }
    }

    /** The picture of a device in use that is kept up to date: only the controls that look different are drawn again. */
    public static final class Live {
        private final MidiTemplate template;
        private final ArgbImage image;
        private final TemplatePicture picture;
        private final IntUnaryOperator background;
        @Nullable private String function;

        /** With {@code scale} pixels to a layout unit and {@code margin} pixels around it, on a color for each row. */
        public Live(MidiTemplate template, double scale, int margin, IntUnaryOperator background, boolean light) {
            this.template = template;
            this.background = background;
            image = blank(template, scale, margin);
            picture = new TemplatePicture(image, scale, margin, new Look(Set.of(), Set.of(), Map.of(), 0, light));
        }

        public ArgbImage image() {
            return image;
        }

        /** Draws the device as it is now; the part of the picture that changed, or null when it is as it was. */
        @Nullable
        public Part show(String function, Look look) {
            var before = picture.look;
            if (look == before && function.equals(this.function)) {
                return null;
            }
            picture.look = look;
            if (!function.equals(this.function) || look.accent() != before.accent()) {
                this.function = function;
                var all = new Part(0, 0, image.width(), image.height());
                draw(all);
                return all;
            }
            Part changed = null;
            for (var control : shown(template, function)) {
                if (!look.of(control.id()).equals(before.of(control.id()))) {
                    var part = part(control.rect());
                    draw(part);
                    changed = changed == null ? part : changed.with(part);
                }
            }
            return changed;
        }

        private void draw(Part part) {
            for (var y = part.y; y < part.y + part.height; y++) {
                Arrays.fill(image.argb(), y * image.width() + part.x, y * image.width() + part.x + part.width, background.applyAsInt(y));
            }
            picture.painter.clip(part.x, part.y, part.width, part.height);
            try {
                picture.draw(template, function, rect -> part(rect).touches(part));
            } finally {
                picture.painter.resetClip();
            }
        }

        /** Where something with this rectangle is drawn, its glow included. */
        private Part part(Rect rect) {
            var box = picture.box(rect);
            var angle = Math.toRadians(box.angle());
            var reach = picture.px(REACH) + 2;
            var reachX = (Math.abs(box.width() * Math.cos(angle)) + Math.abs(box.height() * Math.sin(angle))) / 2 + reach;
            var reachY = (Math.abs(box.width() * Math.sin(angle)) + Math.abs(box.height() * Math.cos(angle))) / 2 + reach;
            var left = Math.clamp((int) Math.floor(box.cx() - reachX), 0, image.width());
            var top = Math.clamp((int) Math.floor(box.cy() - reachY), 0, image.height());
            return new Part(left, top, Math.clamp((int) Math.ceil(box.cx() + reachX), left, image.width()) - left,
                    Math.clamp((int) Math.ceil(box.cy() + reachY), top, image.height()) - top);
        }
    }

    private TemplatePicture(ArgbImage image, double scale, int margin, @Nullable Look look) {
        this.look = look;
        this.margin = margin;
        palette = Palette.of(look != null && look.light());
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
        var image = blank(template, scale, 0);
        for (var y = 0; y < image.height(); y++) {
            Arrays.fill(image.argb(), y * image.width(), (y + 1) * image.width(), Case.of(false).at((double) y / image.height()));
        }
        var picture = new TemplatePicture(image, scale, 0, null);
        var shown = picture.draw(template, function, rect -> true);
        if (ids) {
            shown.forEach(picture::id);
        }
        return PngEncoder.encode(image);
    }

    /** The template of a device in use, on nothing, with {@code scale} pixels to a layout unit. */
    public static ArgbImage of(MidiTemplate template, String function, double scale, Look look) {
        var image = blank(template, scale, 0);
        new TemplatePicture(image, scale, 0, look).draw(template, function, rect -> true);
        return image;
    }

    private static ArgbImage blank(MidiTemplate template, double scale, int margin) {
        var layout = template.layout();
        return new ArgbImage(Math.max(1, (int) Math.round(layout.width() * scale)) + 2 * margin, Math.max(1, (int) Math.round(layout.height() * scale)) + 2 * margin);
    }

    /** One of the {@link #icons()}, {@code side} pixels wide. */
    public static ArgbImage icon(String name, int side, int color) {
        var image = new ArgbImage(side, side);
        new TemplatePicture(image, 1, 0, null).glyph("icons", name, Box.at(0, 0, side, side, 0), color);
        return image;
    }

    /** The controls a device shows in {@code function}. */
    public static List<TemplateControl> shown(MidiTemplate template, String function) {
        return template.controls().stream().filter(c -> c.worksIn() == null || c.worksIn().equals(function)).toList();
    }

    /** Draws what has a rectangle that is {@code drawn}; gives all controls of the function. */
    private List<TemplateControl> draw(MidiTemplate template, String function, Predicate<Rect> drawn) {
        template.layout().decorations().stream().filter(d -> drawn.test(d.rect())).forEach(this::decoration);
        var shown = shown(template, function);
        shown.stream().filter(c -> drawn.test(c.rect())).forEach(c -> control(c, c.switchesTo() != null && c.switchesTo().equals(function)));
        return shown;
    }

    private boolean isHeld(TemplateControl c) {
        return look != null && look.shows() != null && look.shows().held().contains(c.id());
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

    /** What a ring or meter shows, 0–255; null when that isn't known. */
    @Nullable
    private Integer output(TemplateControl c) {
        return look == null || look.shows() == null ? null : look.shows().outputs().getOrDefault(c.id(), 0);
    }

    /** How far a control without ends has turned, in degrees; {@code otherwise} when that isn't known. */
    private double turn(TemplateControl c, double otherwise) {
        return look == null || look.shows() == null ? otherwise : look.shows().turns().getOrDefault(c.id(), otherwise);
    }

    /**
     * One control by itself, without a name on it, for telling which one is meant: at most {@code side} pixels high and wide.
     * Of a long one, such as a fader, it is the middle.
     */
    public static ArgbImage control(TemplateControl control, int side, int accent, boolean light) {
        var round = switch (control.kind()) {
            case knob, encoder, wheel -> true;
            default -> false;
        };
        var least = Math.min(control.rect().w(), control.rect().h());
        var w = round ? least : control.rect().w();
        var h = round ? least : control.rect().h();
        var scale = Math.max(side / Math.max(w, h), side / 3.0 / least);
        var image = new ArgbImage((int) Math.clamp(Math.round(w * scale) + 2, 1, side), (int) Math.clamp(Math.round(h * scale) + 2, 1, side));
        var picture = new TemplatePicture(image, scale, 0, new Look(Set.of(control.id()), Set.of(), Map.of(), accent, light));
        picture.only = new Box(image.width() / 2.0, image.height() / 2.0, w * scale, h * scale, 0);
        picture.control(control, false);
        return image;
    }

    private Box box(Rect r) {
        if (only != null) {
            return only;
        }
        return Box.at(margin + r.x() * scale, margin + r.y() * scale, r.w() * scale, r.h() * scale, r.rotation() == null ? 0 : r.rotation());
    }

    /** What is {@code size} pixels in the UI's drawing. */
    private double px(double size) {
        return size * scale / BASE;
    }

    private void decoration(Decoration d) {
        var box = box(d.rect());
        if (d.kind() == DecorationKind.text) {
            var size = (d.size() == null ? d.rect().h() * 0.8 : d.size()) * scale;
            text("sans", d.text(), box, size, 0.03, d.color() == null ? palette.print : readable(color(d.color(), 0), 0.5), d.align());
            return;
        }
        var image = d.image() == null ? null : pictures.computeIfAbsent(d.image(), url -> Optional.ofNullable(picture(url))).orElse(null);
        if (image == null && look != null) {
            return;
        }
        if (image == null) { // of a kind that isn't read here: where it is, and that it is one
            painter.fill(box, 0, palette.raised);
            painter.stroke(box, 0, px(1), palette.line);
            text("sans", "picture", box, Math.min(box.height() * 0.5, box.width() / 4), 0, palette.print, null);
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
                var at = box.inside(0, 0, side, side);
                var wheel = new Box(at.cx(), at.cy(), side, side, at.angle() + turn(c, 0));
                painter.fillAround(wheel, side, 0, -side * 0.1, side * 0.547, palette.wheel, palette.wheelFar);
                painter.stroke(wheel, side, edge(c), edge(c, palette.line));
                painter.fill(wheel.inside(side * 0.2, -side * 0.25, side * 0.14, side * 0.14), side, palette.dimple);
            }
            case display -> screen(c, box, screenColor(c, Palette.DARK.screen, palette.screen));
            case segmentDisplay -> screen(c, box, screenColor(c, Palette.DARK.digits, palette.digits));
            case led -> {
                var side = Math.min(box.width(), box.height()) * 0.6;
                var led = box.inside(0, 0, side, side);
                if (isLit(c)) {
                    lightEdge(led, side);
                    painter.glow(led, side, px(8), color(c.lightColor(), AMBER));
                }
                painter.fill(led, side, ledColor(c));
            }
            case meter -> meter(box, c.segments() == null ? DEFAULT_SEGMENTS : c.segments(), output(c));
            case button, touch, pad -> button(c, box, pressed);
        }
    }

    /** The thin edge around a light on a light case. */
    private void lightEdge(Box light, double radius) {
        if (palette.edge != CLEAR) {
            painter.stroke(light.inside(0, 0, light.width() + px(2), light.height() + px(2)), radius + px(1), px(1), palette.edge);
        }
    }

    /** One that is wider than high lies down, with its top to the right. */
    private void fader(TemplateControl c, Box box) {
        var length = Math.max(box.width(), box.height());
        var level = level(c);
        var upright = box.height() >= box.width() ? box : new Box(box.cx(), box.cy(), box.height(), length, box.angle() + 90);
        var track = upright.inside(0, 0, px(8), length);
        painter.fill(track, px(4), palette.track);
        painter.stroke(track, px(4), px(1), palette.trackEdge);
        var full = length * level;
        if (full > 0) {
            var fill = upright.inside(0, (length - full) / 2, px(8), full);
            var top = fill.inside(0, -full / 2, 0, 0);
            var bottom = fill.inside(0, full / 2, 0, 0);
            painter.glow(fill, px(4), px(14), AMBER & 0xFFFFFF | 0x66000000);
            painter.fill(fill, px(4), top.cx(), top.cy(), AMBER, bottom.cx(), bottom.cy(), AMBER & 0xFFFFFF | 0x88000000);
            painter.stroke(fill, px(4), px(1), palette.edge);
        }
        var cap = upright.inside(0, (0.5 - level) * length, px(CAP_ACROSS), px(CAP_ALONG));
        var top = cap.inside(0, -cap.height() / 2, 0, 0);
        var bottom = cap.inside(0, cap.height() / 2, 0, 0);
        painter.shadow(cap, px(4), px(2), px(5), palette.capShadow);
        painter.fill(cap, px(4), top.cx(), top.cy(), palette.capTop, bottom.cx(), bottom.cy(), palette.capBottom);
        if (isUsed(c)) {
            painter.stroke(cap, px(4), edge(c), look.accent());
        } else {
            painter.stroke(cap.inside(0, 0, cap.width(), cap.height() - px(2)), px(3), px(1), palette.capEdge);
            painter.fill(cap.inside(0, (px(1) - cap.height()) / 2, cap.width() - px(5), px(1)), 0, palette.capUpper);
            painter.fill(cap.inside(0, (cap.height() - px(1)) / 2, cap.width() - px(5), px(1)), 0, palette.capLower);
        }
    }

    private void knob(TemplateControl c, Box box) {
        var side = Math.min(box.width(), box.height());
        var size = side;
        if (MidiTemplateCodec.showsLevel(c)) {
            size = side * 0.62;
            ring(c, box, side);
        }
        var whole = box.inside(0, 0, size, size);
        painter.stroke(whole, size, px(3), palette.line);
        if (isUsed(c)) {
            painter.stroke(whole, size, edge(c), look.accent());
        }
        var across = size - 2 * px(Math.round(size / px(1) * 0.16));
        var cap = box.inside(0, 0, across, across);
        painter.fillAround(cap, across, -across * 0.12, -across * 0.2, across * 0.673, palette.knob, palette.knobFar);
        painter.innerShadow(cap, across, px(-3), px(7), palette.knobShadow);
        painter.innerShadow(cap, across, px(2), px(4), 0x12FFFFFF);
        painter.stroke(cap, across, px(1), palette.knobEdge);
        var turned = new Box(cap.cx(), cap.cy(), across, across, cap.angle() + turn(c, -135 + 270 * level(c)));
        painter.fill(turned.inside(0, across * 0.21 + px(3) - across / 2, px(3), across * 0.42), px(1.5), palette.pointer);
    }

    /** The LEDs around a knob, filled from the left. */
    private void ring(TemplateControl c, Box box, double side) {
        var count = c.ringLeds() == null ? DEFAULT_RING : c.ringLeds();
        var size = Math.min(4.2, 44 * Math.toRadians(270.0 / (count - 1)) * 0.38) * side / 50;
        var shows = output(c);
        var lit = look == null ? count / 2 + 1 : shows == null ? Math.round(count * look.levels().getOrDefault(c.id(), 0.0))
                : shows <= 0 ? 0 : Math.max(1, Math.round(shows * count / 255d));
        for (var i = 0; i < count; i++) {
            var angle = Math.toRadians(-135 + i * 270.0 / (count - 1));
            var led = box.inside(0.44 * side * Math.sin(angle), -0.44 * side * Math.cos(angle), size, size);
            if (i < lit) {
                painter.glow(led, size, px(4), RING_LIT & 0xFFFFFF | 0xCC000000);
            }
            painter.fill(led, size, i < lit ? RING_LIT : palette.unlit);
        }
    }

    private void screen(TemplateControl c, Box box, int fill) {
        painter.fill(box, px(4), fill);
        painter.stroke(box, px(4), px(1), mixed(fill, palette.screenEdge, 0.9));
        var text = look == null || look.shows() == null ? null : look.shows().texts().get(c.id());
        if (text == null) {
            return;
        }
        var digital = c.kind() == ControlKind.segmentDisplay;
        var ink = inkColor(c, digital ? Palette.DARK.digitInk : Palette.DARK.screenInk, digital ? palette.digitInk : palette.screenInk);
        if (!text.digits().isEmpty()) {
            digits(text.digits(), box, ink);
        }
        if (!text.lines().isEmpty()) {
            var longest = text.lines().stream().mapToInt(String::length).max().orElse(1);
            var size = Math.min((box.height() - px(6)) / text.lines().size() / LINE, (box.width() - px(8)) / (Math.max(1, longest) * 0.61));
            for (var i = 0; i < text.lines().size(); i++) {
                var line = box.inside(0, (i - (text.lines().size() - 1) / 2.0) * size * LINE, longest * size * 0.6, size * LINE);
                text("mono", StringUtils.rightPad(text.lines().get(i), longest), line, size, 0, ink, "start");
            }
        }
    }

    /** The digits of a 7-segment display over its width, their unlit segments just visible. */
    private void digits(List<Integer> digits, Box box, int ink) {
        var cell = (box.width() - px(12)) / digits.size();
        var unit = Math.min((box.height() - px(10)) / DIGIT_HEIGHT, cell / DIGIT_WIDTH);
        var unlit = ink & 0xFFFFFF | 0x17000000;
        for (var i = 0; i < digits.size(); i++) {
            var digit = digits.get(i);
            var middle = (i - (digits.size() - 1) / 2.0) * cell;
            if ((digit & 0x100) != 0) {
                segment(box, middle, unit, 32, 28, 8, 8, ink);
                segment(box, middle, unit, 32, 64, 8, 8, ink);
                continue;
            }
            for (var bit = 0; bit < BARS.length; bit++) {
                var bar = BARS[bit];
                segment(box, middle, unit, bar[0], bar[1], bar[2], bar[3], (digit & 1 << bit) != 0 ? ink : unlit);
            }
            if ((digit & 0x80) != 0) {
                segment(box, middle, unit, 64, 88, 8, 8, ink);
            }
        }
    }

    /** A part of a digit, from its top left corner in the digit's own units. */
    private void segment(Box box, double middle, double unit, double x, double y, double width, double height, int color) {
        painter.fill(box.inside(middle + (x + width / 2 - DIGIT_WIDTH / 2) * unit, (y + height / 2 - DIGIT_HEIGHT / 2) * unit, width * unit, height * unit), 3 * unit, color);
    }

    /** Green, then amber, then red at the top; with half its segments lit when {@code level} (0–255) isn't known of a device without a look. */
    private void meter(Box box, int count, @Nullable Integer level) {
        var upright = box.height() >= box.width();
        var step = (upright ? box.height() : box.width()) / count;
        var length = Math.max(1, step - px(1));
        var lit = level != null ? Math.round(level * count / 255f) : look != null ? 0 : (count + 1) / 2;
        for (var i = 0; i < count; i++) {
            var at = step * (i + 0.5) - step * count / 2;
            var color = i >= lit ? palette.segment : i == count - 1 ? 0xFFFF5A5A : i >= count - 3 ? 0xFFFFB020 : 0xFF5BD17A;
            var segment = upright ? box.inside(0, -at, box.width(), length) : box.inside(at, 0, length, box.height());
            if (i < lit) {
                painter.glow(segment, px(1), px(4), color & 0xFFFFFF | 0x99000000);
            }
            painter.fill(segment, px(1), color);
        }
    }

    private int ledColor(TemplateControl c) {
        if (look == null || look.shows() == null) { // which color it has, not whether it is on
            return color(c.lightColor(), palette.unlit);
        }
        return isLit(c) ? color(c.lightColor(), AMBER) : palette.unlit;
    }

    private boolean isLit(TemplateControl c) {
        return look != null && look.lit().contains(c.id());
    }

    /** One held down is a little darker and lower, one that switched the device to the function shown is pressed in. */
    private void button(TemplateControl c, Box place, boolean pressed) {
        var held = isHeld(c);
        var box = held ? place.inside(0, px(1), place.width(), place.height()) : place;
        var touch = c.kind() == ControlKind.touch;
        var own = touch || c.buttonColor() == null ? null : (Integer) color(c.buttonColor(), palette.raised);
        var lit = !touch && isLit(c);
        var light = color(c.lightColor(), AMBER);
        var fill = lit ? mixed(light, palette.raised, palette == Palette.LIGHT ? 0.5 : 0.3) : touch ? palette.touch : pressed ? palette.pressed
                : own == null ? palette.raised : mixed(own, palette.raised, 0.14);
        if (lit) {
            lightEdge(box, px(6));
            painter.glow(box, px(6), px(10), light & 0xFFFFFF | 0x8C000000);
        }
        painter.fill(box, px(6), held ? darker(fill) : fill);
        if (pressed && !lit && !touch) {
            painter.innerShadow(box, px(6), px(2), px(4), palette.pressedShadow);
        }
        var line = edge(c, lit ? light : own == null ? palette.line : mixed(own, palette.line, 0.5));
        painter.stroke(box, px(6), edge(c), held ? darker(line) : line);
        var face = look == null || look.shows() == null ? null : look.shows().faces().get(c.id());
        if (only != null || face == null && Boolean.TRUE.equals(c.hideLabel())) {
            return;
        }
        var ink = lit ? palette.onLight : pressed || isUsed(c) ? palette.strong : own == null ? palette.print : palette == Palette.LIGHT ? readable(own, 0.45) : mixed(own, 0xFFFFFFFF, 0.75);
        var icon = face == null ? c.icon() : face.icon();
        if (icon != null && hasIcon(icon)) {
            var side = Math.max(px(8), Math.min(box.height(), box.width()) * 0.6);
            glyph("icons", icon, box.inside(0, 0, side, side), ink);
            return;
        }
        var label = face == null || face.text() == null ? c.displayLabel() : face.text();
        if (box.height() >= px(12) && !label.isEmpty()) {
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

    /** The background of a display: one with a color of its own but none for light keeps that in light. */
    private int screenColor(TemplateControl c, int inDark, int now) {
        if (palette == Palette.LIGHT && c.inLight() != null) {
            return color(c.inLight().background(), now);
        }
        return color(c.buttonColor(), c.lightColor() == null ? now : inDark);
    }

    /** The text of a display, chosen the same way. */
    private int inkColor(TemplateControl c, int inDark, int now) {
        if (palette == Palette.LIGHT && c.inLight() != null) {
            return color(c.inLight().text(), now);
        }
        return color(c.lightColor(), c.buttonColor() == null ? now : inDark);
    }

    /** A color chosen for a dark device, darker on a light one. */
    private int readable(int color, double lightest) {
        return palette == Palette.LIGHT ? Shades.noLighter(color, lightest) : color;
    }

    private static int color(@Nullable String hex, int otherwise) {
        return hex == null ? otherwise : 0xFF000000 | Integer.parseInt(hex.substring(1), 16);
    }

    private static int darker(int color) {
        return color & 0xFF000000 | mixed(color, 0xFF000000, 0.88) & 0xFFFFFF;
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
