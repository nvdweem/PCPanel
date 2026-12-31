package com.getpcpanel.integration.volume.overlay;

import java.util.List;

import com.getpcpanel.util.image.Canvas;

/**
 * What an overlay window shows.
 *
 * @param pixels     premultiplied {@code 0xAARRGGBB}, row by row from the top
 * @param width      in the screen's units, as {@code height}
 * @param background the color around everything, {@code 0xRRGGBB}
 * @param areas      what can be pointed at, in pixels; empty for a picture that has nothing to do with the mouse
 */
record OverlayPicture(int[] pixels, int width, int height, int pixelWidth, int pixelHeight, int background, List<Area> areas) {
    /** How much is left of what isn't pointed at. */
    private static final float LEFT = 0.22f;

    /** A part of what goes together as {@code item}: a rectangle whose corners are rounded with a radius of {@code corner}. */
    record Area(int item, float x, float y, float width, float height, float corner) {
        /** How much of the pixel at this place it covers. */
        private float covers(float px, float py) {
            var dx = Math.abs(px - x - width / 2) - width / 2 + corner;
            var dy = Math.abs(py - y - height / 2) - height / 2 + corner;
            var out = (float) Math.hypot(Math.max(0, dx), Math.max(0, dy)) + Math.min(0, Math.max(dx, dy)) - corner;
            return Math.clamp(0.5f - out, 0, 1);
        }
    }

    /** What was drawn on a canvas, which this closes. */
    static OverlayPicture of(Canvas canvas, int background, List<Area> areas) {
        try (canvas) {
            return new OverlayPicture(canvas.premultiplied(), canvas.width(), canvas.height(), canvas.pixelWidth(), canvas.pixelHeight(), background, areas);
        }
    }

    /** The item at a pixel, or -1. */
    int itemAt(int x, int y) {
        return areas.stream().filter(area -> area.covers(x + 0.5f, y + 0.5f) > 0).mapToInt(Area::item).findFirst().orElse(-1);
    }

    /** The same with everything but this item faded into the background; as it is for -1. */
    OverlayPicture pointedAt(int item) {
        var lit = areas.stream().filter(area -> area.item == item).toList();
        if (lit.isEmpty()) {
            return this;
        }
        var out = new int[pixels.length];
        for (var i = 0; i < out.length; i++) {
            out[i] = faded(pixels[i], LEFT);
        }
        for (var area : lit) {
            var right = Math.min(pixelWidth, (int) Math.ceil(area.x + area.width) + 1);
            var bottom = Math.min(pixelHeight, (int) Math.ceil(area.y + area.height) + 1);
            for (var y = Math.max(0, (int) area.y - 1); y < bottom; y++) {
                for (var x = Math.max(0, (int) area.x - 1); x < right; x++) {
                    var covered = area.covers(x + 0.5f, y + 0.5f);
                    if (covered > 0) {
                        var i = y * pixelWidth + x;
                        var kept = LEFT + (1 - LEFT) * covered;
                        // where areas overlap, the one that shows most counts
                        out[i] = covered == 1 ? pixels[i] : out[i] == pixels[i] ? out[i] : faded(pixels[i], kept);
                    }
                }
            }
        }
        return new OverlayPicture(out, width, height, pixelWidth, pixelHeight, background, areas);
    }

    private int faded(int pixel, float part) {
        var alpha = pixel >>> 24;
        var out = alpha;
        for (var shift = 16; shift >= 0; shift -= 8) {
            var around = (background >> shift & 0xFF) * alpha / 255f;
            out = out << 8 | Math.round((pixel >> shift & 0xFF) * part + around * (1 - part));
        }
        return out;
    }
}
