package com.getpcpanel.util.image;

import javax.annotation.Nullable;

/**
 * Draws smooth-edged shapes and pictures onto an {@link ArgbImage} in plain Java, for a picture that is made where there
 * is no graphics toolkit. Sizes are in pixels; {@code rotation} turns a shape clockwise around its center, in degrees.
 */
public final class Painter {
    /** Samples per pixel, each way, of a picture that is drawn at another size than its own. */
    private static final int SAMPLES = 3;

    private final ArgbImage image;

    public Painter(ArgbImage image) {
        this.image = image;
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
        paint(box, 1, (x, y) -> faded(color, 0.5 - distance(box, radius, x, y)));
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

    private void paint(Box box, double margin, Shade shade) {
        var angle = Math.toRadians(box.angle());
        var cos = Math.cos(angle);
        var sin = Math.sin(angle);
        var reachX = (Math.abs(box.width() * cos) + Math.abs(box.height() * sin)) / 2 + margin;
        var reachY = (Math.abs(box.width() * sin) + Math.abs(box.height() * cos)) / 2 + margin;
        var x1 = Math.min(image.width() - 1, (int) Math.ceil(box.cx() + reachX));
        var y1 = Math.min(image.height() - 1, (int) Math.ceil(box.cy() + reachY));
        for (var y = Math.max(0, (int) Math.floor(box.cy() - reachY)); y <= y1; y++) {
            for (var x = Math.max(0, (int) Math.floor(box.cx() - reachX)); x <= x1; x++) {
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
        var under = image.argb()[at];
        var below = (under >>> 24) * (255 - alpha) / 255;
        var total = alpha + below;
        image.argb()[at] = total << 24 | mix(color, under, 16, alpha, below) << 16 | mix(color, under, 8, alpha, below) << 8 | mix(color, under, 0, alpha, below);
    }

    private static int mix(int color, int under, int shift, int alpha, int below) {
        return ((color >> shift & 0xFF) * alpha + (under >> shift & 0xFF) * below) / (alpha + below);
    }
}
