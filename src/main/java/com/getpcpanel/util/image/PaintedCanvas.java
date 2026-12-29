package com.getpcpanel.util.image;

import com.getpcpanel.util.image.Painter.Box;

/** A {@link Canvas} drawn in plain Java by a {@link Painter}, the same on every system; only its text comes from the system. */
public final class PaintedCanvas implements Canvas {
    private final int width;
    private final int height;
    private final float scale;
    private final ArgbImage image;
    private final Painter painter;
    private final TextShaper text;

    /** Closes {@code text} along with itself. */
    public PaintedCanvas(int width, int height, TextShaper text) {
        this(width, height, 1, text);
    }

    /** With {@code scale} pixels to a unit. */
    public PaintedCanvas(int width, int height, float scale, TextShaper text) {
        this.width = width;
        this.height = height;
        this.scale = scale;
        image = new ArgbImage(Math.round(width * scale), Math.round(height * scale));
        painter = new Painter(image);
        this.text = text;
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public int pixelWidth() {
        return image.width();
    }

    @Override
    public int pixelHeight() {
        return image.height();
    }

    private Box box(float x, float y, float w, float h) {
        return Box.at(x * scale, y * scale, w * scale, h * scale, 0);
    }

    @Override
    public void fillRoundRect(float x, float y, float w, float h, float arc, int argb) {
        if (w > 0 && h > 0) {
            painter.fill(box(x, y, w, h), arc * scale / 2, argb);
        }
    }

    @Override
    public void fillRoundRect(float x, float y, float w, float h, float arc, float x1, float y1, int argb1, float x2, float y2, int argb2) {
        if (w > 0 && h > 0) {
            painter.fill(box(x, y, w, h), arc * scale / 2, x1 * scale, y1 * scale, argb1, x2 * scale, y2 * scale, argb2);
        }
    }

    @Override
    public void fillCircle(float x, float y, float size, int argb) {
        fillRoundRect(x, y, size, size, size, argb);
    }

    @Override
    public void clip(float x, float y, float w, float h) {
        painter.clip(x * scale, y * scale, w * scale, h * scale);
    }

    @Override
    public void resetClip() {
        painter.resetClip();
    }

    @Override
    public void drawImage(ArgbImage source, int x, int y, int w, int h) {
        if (w > 0 && h > 0) {
            var near = source.scaledToFit(Math.round(Math.max(w, h) * scale)); // averages what the painter would skip
            painter.picture(box(x, y, w, h), near, 0, 0, near.width(), near.height(), null);
        }
    }

    @Override
    public void setFont(String family, boolean bold, int size) {
        text.setFont(family, bold, Math.round(size * scale));
    }

    @Override
    public int ascent() {
        return Math.round(text.ascent() / scale);
    }

    @Override
    public int descent() {
        return Math.round(text.descent() / scale);
    }

    @Override
    public int stringWidth(String string) {
        return string.isEmpty() ? 0 : (int) Math.ceil(text.width(string) / scale);
    }

    @Override
    public void drawString(String string, int x, int baseline, int argb) {
        if (string.isEmpty()) {
            return;
        }
        var line = text.draw(string);
        painter.mask(line.covered(), line.width(), line.height(), Math.round(x * scale) - line.left(), Math.round(baseline * scale) - line.baseline(), argb);
    }

    @Override
    public int[] premultiplied() {
        var out = image.argb().clone();
        var straight = 0;
        var multiplied = 0; // of that color: a pixel is mostly the same as the one before it
        for (var i = 0; i < out.length; i++) {
            var pixel = out[i];
            var a = pixel >>> 24;
            if (a == 0xFF) {
                continue;
            }
            if (pixel != straight) {
                straight = pixel;
                multiplied = a << 24 | times(pixel >> 16, a) << 16 | times(pixel >> 8, a) << 8 | times(pixel, a);
            }
            out[i] = multiplied;
        }
        return out;
    }

    private static int times(int channel, int alpha) {
        return ((channel & 0xFF) * alpha + 127) / 255;
    }

    @Override
    public ArgbImage toImage() {
        return new ArgbImage(image.width(), image.height(), image.argb().clone());
    }

    @Override
    public void close() {
        text.close();
    }
}
