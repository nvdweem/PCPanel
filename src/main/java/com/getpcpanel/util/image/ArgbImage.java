package com.getpcpanel.util.image;

/**
 * An image as plain pixels: {@code width * height} ints, row by row from the top, each {@code 0xAARRGGBB} with
 * straight (not premultiplied) alpha. It is what icons are passed around as, so nothing that only moves an icon
 * from its source to the overlay or to a PNG needs a graphics toolkit.
 */
public record ArgbImage(int width, int height, int[] argb) {
    public ArgbImage {
        if (width <= 0 || height <= 0 || argb.length != width * height) {
            throw new IllegalArgumentException("An image of " + width + "x" + height + " needs " + (long) width * height + " pixels, got " + argb.length);
        }
    }

    public ArgbImage(int width, int height) {
        this(width, height, new int[width * height]);
    }

    public int getRGB(int x, int y) {
        return argb[y * width + x];
    }

    /** This image with its corners rounded off, with a radius of {@code part} of its shortest side. */
    public ArgbImage rounded(double part) {
        var radius = Math.min(width, height) * part;
        var out = argb.clone();
        for (var y = 0; y < height; y++) {
            for (var x = 0; x < width; x++) {
                var dx = radius - Math.min(x + 0.5, width - x - 0.5);
                var dy = radius - Math.min(y + 0.5, height - y - 0.5);
                if (dx > 0 && dy > 0) {
                    var covered = Math.clamp(radius - Math.hypot(dx, dy) + 0.5, 0, 1);
                    var pixel = out[y * width + x];
                    out[y * width + x] = (int) Math.round((pixel >>> 24) * covered) << 24 | pixel & 0xFFFFFF;
                }
            }
        }
        return new ArgbImage(width, height, out);
    }

    /**
     * This image shrunk to fit in {@code max} by {@code max} pixels, keeping its shape; this image itself when it fits
     * already. Each new pixel is the average of the pixels it covers, weighted by their alpha, so a transparent
     * surrounding does not darken the edges.
     */
    public ArgbImage scaledToFit(int max) {
        if (width <= max && height <= max) {
            return this;
        }
        var scale = Math.min((double) max / width, (double) max / height);
        var w = Math.max(1, (int) Math.round(width * scale));
        var h = Math.max(1, (int) Math.round(height * scale));
        var out = new int[w * h];
        for (var y = 0; y < h; y++) {
            var y0 = y * height / h;
            var y1 = Math.max(y0 + 1, (y + 1) * height / h);
            for (var x = 0; x < w; x++) {
                var x0 = x * width / w;
                var x1 = Math.max(x0 + 1, (x + 1) * width / w);
                long a = 0;
                long r = 0;
                long g = 0;
                long b = 0;
                for (var sy = y0; sy < y1; sy++) {
                    for (var sx = x0; sx < x1; sx++) {
                        var pixel = argb[sy * width + sx];
                        var alpha = pixel >>> 24;
                        a += alpha;
                        r += (long) (pixel >> 16 & 0xFF) * alpha;
                        g += (long) (pixel >> 8 & 0xFF) * alpha;
                        b += (long) (pixel & 0xFF) * alpha;
                    }
                }
                var count = (long) (y1 - y0) * (x1 - x0);
                out[y * w + x] = a == 0 ? 0 : (int) ((a + count / 2) / count) << 24 | (int) ((r + a / 2) / a) << 16 | (int) ((g + a / 2) / a) << 8 | (int) ((b + a / 2) / a);
            }
        }
        return new ArgbImage(w, h, out);
    }
}
