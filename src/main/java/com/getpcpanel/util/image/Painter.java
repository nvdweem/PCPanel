package com.getpcpanel.util.image;

import java.util.Arrays;

import javax.annotation.Nullable;

/**
 * Draws smooth-edged shapes and pictures onto an {@link ArgbImage} in plain Java, for a picture that is made where there
 * is no graphics toolkit. Sizes are in pixels; {@code rotation} turns a shape clockwise around its center, in degrees.
 */
public final class Painter {
    /** Samples per pixel, each way, of a picture that is drawn at another size than its own. */
    private static final int SAMPLES = 3;

    private final ArgbImage image;
    /** The pixels drawn on: from the first of each pair up to the second. */
    private int clipLeft;
    private int clipTop;
    private int clipRight;
    private int clipBottom;
    /** The last color put over another, and what came of it: most pixels of a shape are the same as the one before. */
    private int lastColor;
    private int lastUnder;
    private int lastResult;

    public Painter(ArgbImage image) {
        this.image = image;
        resetClip();
    }

    /** Draws only on the pixels whose middle lies in this rectangle, until {@link #resetClip}. */
    public void clip(double x, double y, double width, double height) {
        clipLeft = Math.clamp(Math.round(x), 0, image.width());
        clipTop = Math.clamp(Math.round(y), 0, image.height());
        clipRight = Math.clamp(Math.round(x + width), 0, image.width());
        clipBottom = Math.clamp(Math.round(y + height), 0, image.height());
    }

    public void resetClip() {
        clipLeft = 0;
        clipTop = 0;
        clipRight = image.width();
        clipBottom = image.height();
    }

    /** A box around {@code cx}, {@code cy}; {@code angle} in degrees. */
    public record Box(double cx, double cy, double width, double height, double angle) {
        public static Box at(double x, double y, double width, double height, double angle) {
            return new Box(x + width / 2, y + height / 2, width, height, angle);
        }

        /** A box of its own size at {@code dx}, {@code dy} from this one's center, turned along with it. */
        public Box inside(double dx, double dy, double w, double h) {
            var a = Math.toRadians(angle);
            return new Box(cx + dx * Math.cos(a) - dy * Math.sin(a), cy + dx * Math.sin(a) + dy * Math.cos(a), w, h, angle);
        }
    }

    @FunctionalInterface
    private interface Shade {
        /** The color at a place measured from the box's center, along its own sides. */
        int at(double x, double y);
    }

    /** A box with rounded corners; one with a radius of half its size is a circle. */
    public void fill(Box box, double radius, int color) {
        if (box.angle() == 0) {
            fillUpright(box, radius, null, y -> color);
            return;
        }
        paint(box, 1, (x, y) -> faded(color, 0.5 - distance(box, radius, x, y)));
    }

    /** Such a box, whose color runs from {@code from} at one place in the image to {@code to} at another. */
    public void fill(Box box, double radius, double x1, double y1, int from, double x2, double y2, int to) {
        var dx = x2 - x1;
        var dy = y2 - y1;
        var length = dx * dx + dy * dy;
        if (box.angle() == 0 && dx == 0) {
            fillUpright(box, radius, null, y -> between(from, to, along((y - y1) * dy, length)));
            return;
        }
        if (box.angle() == 0 && dy == 0) {
            fillUpright(box, radius, x -> between(from, to, along((x - x1) * dx, length)), null);
            return;
        }
        var a = Math.toRadians(box.angle());
        var cos = Math.cos(a);
        var sin = Math.sin(a);
        paint(box, 1, (x, y) -> {
            var px = box.cx() + x * cos - y * sin;
            var py = box.cy() + x * sin + y * cos;
            return faded(between(from, to, along((px - x1) * dx + (py - y1) * dy, length)), 0.5 - distance(box, radius, x, y));
        });
    }

    /** Such a box, colored in circles around {@code fromX}, {@code fromY} (from its center, along its sides): {@code from} there, {@code to} from {@code reach} away on. */
    public void fillAround(Box box, double radius, double fromX, double fromY, double reach, int from, int to) {
        paint(box, 1, (x, y) -> faded(between(from, to, Math.min(Math.hypot(x - fromX, y - fromY) / reach, 1)), 0.5 - distance(box, radius, x, y)));
    }

    /** The glow around such a box, as CSS's {@code box-shadow} with this blur; nothing under the box itself. */
    public void glow(Box box, double radius, double blur, int color) {
        shadow(box, radius, 0, blur, color);
    }

    /** The same, moved {@code down} along the box's own side: the shadow it casts. */
    public void shadow(Box box, double radius, double down, double blur, int color) {
        var spread = Math.max(blur / 2, 0.01);
        paint(box, blur * 1.5 + down + 1, (x, y) -> {
            var outside = distance(box, radius, x, y) + 0.5;
            return outside <= 0 ? 0 : faded(color, blurred(box, radius, spread, x, y - down) * Math.min(outside, 1));
        });
    }

    /** The shadow that the edge of such a box casts inside it, moved down by {@code down}: an {@code inset} one in CSS. */
    public void innerShadow(Box box, double radius, double down, double blur, int color) {
        var spread = Math.max(blur / 2, 0.01);
        paint(box, 1, (x, y) -> faded(color, (1 - blurred(box, radius, spread, x, y - down)) * Math.clamp(0.5 - distance(box, radius, x, y), 0, 1)));
    }

    /** How much of a blurred box there is at a place: exact for one with square corners, close to it for a circle. */
    private static double blurred(Box box, double radius, double spread, double x, double y) {
        var halfWidth = box.width() / 2;
        var halfHeight = box.height() / 2;
        if (box.width() == box.height() && radius >= halfWidth) {
            return below((halfWidth - Math.hypot(x, y)) / spread) * (1 - Math.exp(-halfWidth * halfWidth / (2 * spread * spread)));
        }
        return (below((x + halfWidth) / spread) - below((x - halfWidth) / spread)) * (below((y + halfHeight) / spread) - below((y - halfHeight) / spread));
    }

    /** The part of a normal distribution below {@code z}. */
    private static double below(double z) {
        if (z > 4 || z < -4) {
            return z > 0 ? 1 : 0;
        }
        var t = 1 / (1 + 0.2316419 * Math.abs(z));
        var above = 0.3989423 * Math.exp(-z * z / 2) * t * (0.3193815 + t * (-0.3565638 + t * (1.781478 + t * (-1.821256 + t * 1.330274))));
        return z > 0 ? 1 - above : above;
    }

    private static double along(double part, double length) {
        return length == 0 ? 0 : Math.clamp(part / length, 0, 1);
    }

    @FunctionalInterface
    private interface Line {
        /** The color of the row or column of pixels whose middle is here. */
        int at(double middle);
    }

    /**
     * Fills a box that isn't turned, with a color per column or else per row. Only the pixels at its edge are worked out one by
     * one; all others are covered whole.
     */
    private void fillUpright(Box box, double radius, @Nullable Line columns, @Nullable Line rows) {
        var halfWidth = box.width() / 2;
        var halfHeight = box.height() / 2;
        var left = Math.max(clipLeft, (int) Math.floor(box.cx() - halfWidth - 1));
        var right = Math.min(clipRight, (int) Math.ceil(box.cx() + halfWidth + 1) + 1);
        var top = Math.max(clipTop, (int) Math.floor(box.cy() - halfHeight - 1));
        var bottom = Math.min(clipBottom, (int) Math.ceil(box.cy() + halfHeight + 1) + 1);
        if (left >= right) {
            return;
        }
        var colors = new int[right - left];
        if (columns != null) {
            for (var x = left; x < right; x++) {
                colors[x - left] = columns.at(x + 0.5);
            }
        }
        var r = Math.min(radius, Math.min(halfWidth, halfHeight));
        for (var y = top; y < bottom; y++) {
            var dy = y + 0.5 - box.cy();
            if (rows != null) {
                Arrays.fill(colors, rows.at(y + 0.5));
            }
            // How far to each side of the middle the pixels are covered whole; next to a rounded corner, up to where it starts.
            var whole = Math.abs(dy) > halfHeight - 0.5 ? -1 : Math.abs(dy) > halfHeight - r ? Math.min(halfWidth - r, halfWidth - 0.5) : halfWidth - 0.5;
            var from = whole < 0 ? right : Math.clamp((int) Math.ceil(box.cx() - whole - 0.5), left, right);
            var to = whole < 0 ? right : Math.clamp((int) Math.floor(box.cx() + whole - 0.5) + 1, from, right);
            var row = y * image.width();
            edge(box, radius, colors, left, left, from, y);
            for (var x = from; x < to; x++) {
                blend(row + x, colors[x - left]);
            }
            edge(box, radius, colors, left, to, right, y);
        }
    }

    private void edge(Box box, double radius, int[] colors, int left, int from, int to, int y) {
        for (var x = from; x < to; x++) {
            blend(y * image.width() + x, faded(colors[x - left], 0.5 - distance(box, radius, x + 0.5 - box.cx(), y + 0.5 - box.cy())));
        }
    }

    private static int between(int from, int to, double along) {
        var out = 0;
        for (var shift = 24; shift >= 0; shift -= 8) {
            out |= (int) Math.round((from >>> shift & 0xFF) * (1 - along) + (to >>> shift & 0xFF) * along) << shift;
        }
        return out;
    }

    /** Colors the pixels from {@code left}, {@code top} by how covered each is (0..255), row by row. */
    public void mask(byte[] covered, int width, int height, int left, int top, int color) {
        for (var y = Math.max(clipTop, top); y < Math.min(clipBottom, top + height); y++) {
            for (var x = Math.max(clipLeft, left); x < Math.min(clipRight, left + width); x++) {
                blend(y * image.width() + x, faded(color, (covered[(y - top) * width + x - left] & 0xFF) / 255d));
            }
        }
    }

    /** The border of such a box, {@code thickness} wide and inside its edge. */
    public void stroke(Box box, double radius, double thickness, int color) {
        paint(box, 1, (x, y) -> {
            var d = distance(box, radius, x, y);
            return faded(color, Math.min(0.5 - d, d + thickness + 0.5));
        });
    }

    /** Draws the part of {@code source} from {@code sx}, {@code sy} over the box; {@code tint} colors a picture that only holds how covered a place is. */
    public void picture(Box box, ArgbImage source, int sx, int sy, int sw, int sh, @Nullable Integer tint) {
        var left = box.cx() - box.width() / 2;
        var top = box.cy() - box.height() / 2;
        if (tint == null && box.angle() == 0 && box.width() == sw && box.height() == sh && left == Math.rint(left) && top == Math.rint(top)) {
            copy(source, sx, sy, sw, sh, (int) left, (int) top);
            return;
        }
        paint(box, 0, (x, y) -> {
            double a = 0;
            double r = 0;
            double g = 0;
            double b = 0;
            for (var i = 0; i < SAMPLES * SAMPLES; i++) {
                var u = (x + (i % SAMPLES + 0.5) / SAMPLES - 0.5) / box.width() + 0.5;
                var v = (y + (i / SAMPLES + 0.5) / SAMPLES - 0.5) / box.height() + 0.5;
                if (u < 0 || v < 0 || u >= 1 || v >= 1) {
                    continue;
                }
                var pixel = source.getRGB(sx + (int) (u * sw), sy + (int) (v * sh));
                var alpha = tint == null ? pixel >>> 24 : pixel & 0xFF;
                var color = tint == null ? pixel : tint;
                a += alpha;
                r += (color >> 16 & 0xFF) * alpha;
                g += (color >> 8 & 0xFF) * alpha;
                b += (color & 0xFF) * alpha;
            }
            return a == 0 ? 0 : (int) Math.round(a / (SAMPLES * SAMPLES)) << 24 | (int) (r / a) << 16 | (int) (g / a) << 8 | (int) (b / a);
        });
    }

    /** Draws a part of a picture pixel for pixel. */
    private void copy(ArgbImage source, int sx, int sy, int width, int height, int left, int top) {
        for (var y = Math.max(clipTop, top); y < Math.min(clipBottom, top + height); y++) {
            for (var x = Math.max(clipLeft, left); x < Math.min(clipRight, left + width); x++) {
                blend(y * image.width() + x, source.getRGB(sx + x - left, sy + y - top));
            }
        }
    }

    private void paint(Box box, double margin, Shade shade) {
        var angle = Math.toRadians(box.angle());
        var cos = Math.cos(angle);
        var sin = Math.sin(angle);
        var reachX = (Math.abs(box.width() * cos) + Math.abs(box.height() * sin)) / 2 + margin;
        var reachY = (Math.abs(box.width() * sin) + Math.abs(box.height() * cos)) / 2 + margin;
        var x1 = Math.min(clipRight - 1, (int) Math.ceil(box.cx() + reachX));
        var y1 = Math.min(clipBottom - 1, (int) Math.ceil(box.cy() + reachY));
        for (var y = Math.max(clipTop, (int) Math.floor(box.cy() - reachY)); y <= y1; y++) {
            for (var x = Math.max(clipLeft, (int) Math.floor(box.cx() - reachX)); x <= x1; x++) {
                var dx = x + 0.5 - box.cx();
                var dy = y + 0.5 - box.cy();
                blend(y * image.width() + x, shade.at(dx * cos + dy * sin, dy * cos - dx * sin));
            }
        }
    }

    /** How far a place lies outside the rounded box; negative inside it. */
    private static double distance(Box box, double radius, double x, double y) {
        var r = Math.min(radius, Math.min(box.width(), box.height()) / 2);
        var dx = Math.abs(x) - box.width() / 2 + r;
        var dy = Math.abs(y) - box.height() / 2 + r;
        return Math.hypot(Math.max(dx, 0), Math.max(dy, 0)) + Math.min(Math.max(dx, dy), 0) - r;
    }

    private static int faded(int color, double covered) {
        return (int) Math.round((color >>> 24) * Math.clamp(covered, 0, 1)) << 24 | color & 0xFFFFFF;
    }

    private void blend(int at, int color) {
        var alpha = color >>> 24;
        if (alpha == 0) {
            return;
        }
        var pixels = image.argb();
        var under = pixels[at];
        if (alpha == 0xFF || under == 0) {
            pixels[at] = color;
            return;
        }
        if (color != lastColor || under != lastUnder) {
            lastResult = over(color, alpha, under);
            lastColor = color;
            lastUnder = under;
        }
        pixels[at] = lastResult;
    }

    private static int over(int color, int alpha, int under) {
        var below = (under >>> 24) * (255 - alpha) / 255;
        var total = alpha + below;
        return total << 24 | mix(color, under, 16, alpha, below) << 16 | mix(color, under, 8, alpha, below) << 8 | mix(color, under, 0, alpha, below);
    }

    private static int mix(int color, int under, int shift, int alpha, int below) {
        return ((color >> shift & 0xFF) * alpha + (under >> shift & 0xFF) * below) / (alpha + below);
    }
}
