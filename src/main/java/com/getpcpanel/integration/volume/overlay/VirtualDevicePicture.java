package com.getpcpanel.integration.volume.overlay;

import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Case;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Look;
import com.getpcpanel.util.image.Canvas;
import com.getpcpanel.util.image.SystemCanvas;

/**
 * The picture of a virtual device to use with the mouse: the device as Home draws it, below a narrow strip with its name, to
 * drag it by, and a cross to close it, all on one case as Home's. The dots in the corner at the bottom right are to drag it
 * larger or smaller by. Only what changes on the device is drawn again.
 */
final class VirtualDevicePicture {
    /** The room a device takes at its usual size, in units of the screen; a wide one gets more width. */
    private static final double TALL_WIDTH = 520;
    private static final double TALL_HEIGHT = 580;
    private static final double WIDE_WIDTH = 940;
    private static final double WIDE_HEIGHT = 380;
    private static final double WIDE = 1.4;
    /** How much of the free part of the screen it takes at most. */
    private static final double MOST = 0.92;

    private static final int PAD = 12;
    private static final int STRIP = 30;
    private static final int TITLE = 13;
    private static final int CLOSE = 30;
    /** The most a corner is rounded, in units of the screen. */
    private static final int CORNER = 2 * STRIP;
    /** The edge of the case, which the device's glow stays off, in units of the screen. */
    private static final int EDGE = 2;
    /** Half a fader's cap across and along it, in units of the layout. */
    private static final double CAP_ACROSS = 5;
    /** The dots to change the size by: how far the outermost is from the round of the corner, how far apart they are, and their radius, in units of the screen. */
    private static final double DOT_FROM = 5;
    private static final double DOT_APART = 5;
    private static final double DOT_RADIUS = 1.4;
    /** The part of the corner that takes the mouse for them, in units of the screen. */
    private static final int STRETCH = 20;
    private static final double CAP_ALONG = 3;

    /** What is at a place: the cross, the corner to change the size by, the control there, or else the device or strip itself, to drag it by. */
    record Hit(boolean close, boolean stretch, @Nullable TemplateControl control) {
        static final Hit NOTHING = new Hit(false, false, null);
    }

    /** Rows of the picture that changed. */
    record Rows(int top, int count) {
    }

    /**
     * How large everything comes out, less than asked for when the screen has no room. All but the last in units of the screen.
     *
     * @param units to a unit of the layout
     * @param pad   around the device
     * @param above the device: the strip, and room for the highest cap
     * @param wide  the whole picture
     * @param high  the whole picture
     * @param deviceWidth in pixels
     */
    private record Measures(double units, double pad, double above, int wide, int high, int deviceWidth) {
        static Measures of(MidiTemplate template, Case chassis, float size, float scale, OverlayPlace.Rect room) {
            var layout = template.layout();
            var wide = layout.width() > layout.height() * WIDE;
            var perSize = Math.min((wide ? WIDE_WIDTH : TALL_WIDTH) / layout.width(), (wide ? WIDE_HEIGHT : TALL_HEIGHT) / layout.height());
            var reach = template.controls().stream().filter(c -> c.kind() == ControlKind.fader).mapToDouble(VirtualDevicePicture::above).max().orElse(0);
            var most = Math.min((MOST * room.width() / scale - 2 * PAD) / (layout.width() + 2 * chassis.padding()),
                    (MOST * room.height() / scale - STRIP - PAD) / (layout.height() + 2 * chassis.padding() + reach));
            var units = Math.max(Math.min(perSize * size, most), 0.01);
            var pad = Math.max(PAD, chassis.padding() * units);
            var above = Math.max(STRIP + reach * units, pad);
            var deviceWidth = (int) Math.round(layout.width() * units * scale);
            var deviceHeight = (int) Math.round(layout.height() * units * scale);
            return new Measures(units, pad, above, (int) Math.ceil(deviceWidth / scale + 2 * pad), (int) Math.ceil(deviceHeight / scale + above + pad),
                    deviceWidth);
        }
    }

    /**
     * The size in which its corner is at this place, in pixels from the opposite one: as wide or as high as asked, whichever is
     * larger, and never wider or higher than {@code most}.
     */
    static float sizeFor(MidiTemplate template, OverlayColors colors, float scale, OverlayPlace.Rect room, int toWidth, int toHeight, int mostWidth, int mostHeight, float least, float largest) {
        var chassis = Case.of(colors.light());
        var low = least;
        var high = largest;
        while (high - low > 0.0005f) {
            var size = (low + high) / 2;
            var measures = Measures.of(template, chassis, size, scale, room);
            var width = measures.wide * scale;
            var height = measures.high * scale;
            if ((width <= toWidth || height <= toHeight) && width <= mostWidth && height <= mostHeight) {
                low = size;
            } else {
                high = size;
            }
        }
        return low;
    }

    private final MidiTemplate template;
    private final TemplatePicture.Live live;
    /** Pixels to a unit of the layout. */
    private final double unit;
    private final Case chassis;
    private final float scale;
    private final int[] pixels;
    private final int width;
    private final int height;
    private final int left;
    private final int top;
    /** The height of the strip with the name, which the device is never drawn on. */
    private final int strip;
    private String function = TemplateControl.NORMAL;
    private boolean drawn;
    /** Pixels around the device that are drawn along with it, for a light at its edge to glow on. */
    private final int margin;
    /** The radius of the case's corners, in pixels. */
    private final double corner;
    /** How far the cross stays from the side, in pixels. */
    private final int indent;
    @Nullable private Look look;

    /**
     * @param size  of its usual size
     * @param scale pixels to a unit of the screen
     * @param room  the free part of the screen, in pixels
     */
    VirtualDevicePicture(String name, MidiTemplate template, OverlayColors colors, String font, float size, float scale, OverlayPlace.Rect room) {
        this.template = template;
        this.scale = scale;
        chassis = Case.of(colors.light());
        var measures = Measures.of(template, chassis, size, scale, room);
        var units = measures.units;
        unit = units * scale;
        var corner = Math.min(CORNER, chassis.corner() * units);
        this.corner = corner * scale;
        margin = (int) ((measures.pad - EDGE) * scale);
        var deviceWidth = measures.deviceWidth;
        var above = measures.above;
        var wideAs = measures.wide;
        var highAs = measures.high;
        var inset = (int) Math.ceil(Math.max(0, corner - Math.sqrt(Math.max(0, corner * corner - Math.pow(Math.max(0, corner - 9), 2)))));
        indent = Math.round(inset * scale);
        try (var canvas = SystemCanvas.create(wideAs, highAs, scale)) {
            frame(canvas, name, chassis, (float) corner, inset, font);
            pixels = canvas.premultiplied();
            width = canvas.pixelWidth();
            height = canvas.pixelHeight();
        }
        left = (width - deviceWidth) / 2;
        top = (int) Math.round(above * scale);
        strip = Math.round(STRIP * scale);
        live = new TemplatePicture.Live(template, unit, margin, y -> chassis.at((double) (top - margin + y) / height), colors.light());
    }

    private static void frame(Canvas canvas, String name, Case chassis, float corner, int inset, String font) {
        var width = canvas.width();
        var height = canvas.height();
        canvas.fillRoundRect(0, 0, width, height, 2 * corner, chassis.edge());
        canvas.fillRoundRect(1, 1, width - 2, height - 2, 2 * corner - 2, 0, 0, chassis.top(), 0, height, chassis.bottom());
        var grip = Math.max(PAD, inset + 6);
        for (var i = 0; i < 6; i++) {
            canvas.fillCircle(grip + i % 2 * 5, 9 + i / 2 * 5, 2.5f, chassis.print());
        }
        canvas.setFont(font, true, TITLE);
        var from = grip + 18;
        var close = width - CLOSE - inset;
        canvas.drawString(cut(canvas, name, close - from), from, (STRIP + canvas.ascent() - canvas.descent()) / 2, chassis.print());
        for (var i = 0; i <= 18; i++) { // the cross
            var at = i * 0.5f;
            canvas.fillCircle(close + 9 + at, 10 + at, 1.6f, chassis.print());
            canvas.fillCircle(close + 18 - at, 10 + at, 1.6f, chassis.print());
        }
    }

    private static String cut(Canvas canvas, String text, int room) {
        var line = text;
        while (!line.isEmpty() && canvas.stringWidth(line) > room) {
            line = StringUtils.stripEnd(line.substring(0, line.offsetByCodePoints(line.length(), -1)), null);
        }
        return line;
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    /** Premultiplied, row by row. */
    int[] pixels() {
        return pixels;
    }

    double unit() {
        return unit;
    }

    float scale() {
        return scale;
    }

    /** Draws the device as it is now; the rows that changed, or null when none did. */
    @Nullable
    Rows show(String function, Look look) {
        this.function = function;
        this.look = look;
        var changed = live.show(function, look);
        if (changed != null) {
            var image = live.image();
            for (var y = Math.max(changed.y(), strip - top + margin); y < changed.y() + changed.height(); y++) { // opaque, so nothing to premultiply
                var row = top - margin + y;
                var side = side(row);
                var from = Math.max(left - margin + changed.x(), side);
                var to = Math.min(left - margin + changed.x() + changed.width(), width - side);
                if (from < to) {
                    System.arraycopy(image.argb(), y * image.width() + from - left + margin, pixels, row * width + from, to - from);
                }
            }
        }
        if (!drawn || changed != null) {
            dots();
        }
        if (!drawn) {
            drawn = true;
            return new Rows(0, height);
        }
        return changed == null || changed.height() == 0 ? null : new Rows(top - margin + changed.y(), changed.height());
    }

    /** The dots in the corner, over whatever of the device is drawn there. */
    private void dots() {
        var from = fromCorner() + DOT_FROM * scale;
        var apart = DOT_APART * scale;
        dot(from, from);
        dot(from + apart, from);
        dot(from, from + apart);
    }

    private void dot(double fromRight, double fromBottom) {
        var x = width - fromRight;
        var y = height - fromBottom;
        var radius = DOT_RADIUS * scale;
        for (var row = (int) (y - radius - 1); row <= y + radius + 1; row++) {
            for (var column = (int) (x - radius - 1); column <= x + radius + 1; column++) {
                var part = Math.clamp(radius + 0.5 - Math.hypot(column + 0.5 - x, row + 0.5 - y), 0, 1);
                if (part > 0) {
                    pixels[row * width + column] = mixed(chassis.at((double) row / height), chassis.print(), part);
                }
            }
        }
    }

    private static int mixed(int under, int over, double part) {
        var mixed = 0xFF;
        for (var shift = 16; shift >= 0; shift -= 8) {
            mixed = mixed << 8 | (int) Math.round((under >> shift & 0xFF) * (1 - part) + (over >> shift & 0xFF) * part);
        }
        return mixed;
    }

    /** How far the round of a corner stays from both sides, in pixels. */
    private double fromCorner() {
        return corner * (1 - Math.sqrt(0.5));
    }

    /** How far from the sides a row of the case is whole: more where its corners are round. */
    private int side(int row) {
        var edge = EDGE * scale;
        var into = Math.max(0, corner - Math.min(row, height - 1 - row));
        return (int) Math.ceil(edge + corner - Math.sqrt(Math.max(0, corner * corner - into * into)));
    }

    /** How far a fader's cap reaches above the layout when it stands highest, in units of the layout. */
    private static double above(TemplateControl fader) {
        var rect = fader.rect();
        var angle = Math.toRadians((rect.rotation() == null ? 0 : rect.rotation()) + (rect.w() > rect.h() ? 90 : 0));
        var cos = Math.abs(Math.cos(angle));
        var highest = rect.y() + rect.h() / 2 - Math.max(rect.w(), rect.h()) / 2 * cos;
        return Math.max(0, CAP_ALONG * cos + CAP_ACROSS * Math.abs(Math.sin(angle)) - highest);
    }

    /** What is at a pixel of the picture. */
    Hit at(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            return Hit.NOTHING;
        }
        if (y < strip) {
            return new Hit(x >= width - CLOSE * scale - indent, false, null);
        }
        var shown = TemplatePicture.shown(template, function);
        var control = at(shown, (x + 0.5 - left) / unit, (y + 0.5 - top) / unit);
        var corner = fromCorner() + STRETCH * scale;
        return new Hit(false, control == null && x >= width - corner && y >= height - corner, control);
    }

    /** The control here, in units of the layout; of two over each other the one drawn last. A fader's cap reaches out of its own place. */
    @Nullable
    private TemplateControl at(List<TemplateControl> shown, double x, double y) {
        return shown.reversed().stream().filter(control -> covers(control.rect(), x, y)).findFirst()
                    .or(() -> shown.reversed().stream().filter(control -> control.kind() == ControlKind.fader && covers(cap(control), x, y)).findFirst()).orElse(null);
    }

    private Rect cap(TemplateControl fader) {
        var rect = fader.rect();
        var level = look == null ? 0.5 : look.levels().getOrDefault(fader.id(), 0.5);
        var lies = rect.w() > rect.h();
        var angle = Math.toRadians((rect.rotation() == null ? 0 : rect.rotation()) + (lies ? 90 : 0));
        var up = (level - 0.5) * Math.max(rect.w(), rect.h());
        var across = lies ? CAP_ALONG : CAP_ACROSS;
        var along = lies ? CAP_ACROSS : CAP_ALONG;
        return new Rect(rect.x() + rect.w() / 2 + up * Math.sin(angle) - across, rect.y() + rect.h() / 2 - up * Math.cos(angle) - along, 2 * across, 2 * along, rect.rotation());
    }

    private static boolean covers(Rect rect, double x, double y) {
        var angle = Math.toRadians(rect.rotation() == null ? 0 : rect.rotation());
        var dx = x - rect.x() - rect.w() / 2;
        var dy = y - rect.y() - rect.h() / 2;
        return Math.abs(dx * Math.cos(angle) + dy * Math.sin(angle)) <= rect.w() / 2 && Math.abs(dy * Math.cos(angle) - dx * Math.sin(angle)) <= rect.h() / 2;
    }
}
