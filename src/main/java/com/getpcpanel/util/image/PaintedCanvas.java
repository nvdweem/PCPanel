package com.getpcpanel.util.image;

import com.getpcpanel.util.image.Painter.Box;

/** A {@link Canvas} drawn in plain Java by a {@link Painter}, the same on every system; only its text comes from the system. */
public final class PaintedCanvas implements Canvas {
    private final ArgbImage image;
    private final Painter painter;
    private final TextShaper text;

    /** Closes {@code text} along with itself. */
    public PaintedCanvas(int width, int height, TextShaper text) {
        image = new ArgbImage(width, height);
        painter = new Painter(image);
        this.text = text;
    }

    @Override
    public int width() {
        return image.width();
    }

    @Override
    public int height() {
        return image.height();
    }

    @Override
    public void fillRoundRect(float x, float y, float w, float h, float arc, int argb) {
        if (w > 0 && h > 0) {
            painter.fill(Box.at(x, y, w, h, 0), arc / 2, argb);
        }
    }

    @Override
    public void fillRoundRect(float x, float y, float w, float h, float arc, float x1, float y1, int argb1, float x2, float y2, int argb2) {
        if (w > 0 && h > 0) {
            painter.fill(Box.at(x, y, w, h, 0), arc / 2, x1, y1, argb1, x2, y2, argb2);
        }
    }

    @Override
    public void fillCircle(float x, float y, float size, int argb) {
        fillRoundRect(x, y, size, size, size, argb);
    }

    @Override
    public void clip(float x, float y, float w, float h) {
        painter.clip(x, y, w, h);
    }

    @Override
    public void resetClip() {
        painter.resetClip();
    }

    @Override
    public void drawImage(ArgbImage source, int x, int y, int w, int h) {
        if (w > 0 && h > 0) {
            var near = source.scaledToFit(Math.max(w, h)); // averages what the painter would skip
            painter.picture(Box.at(x, y, w, h, 0), near, 0, 0, near.width(), near.height(), null);
        }
    }

    @Override
    public void setFont(String family, boolean bold, int size) {
        text.setFont(family, bold, size);
    }

    @Override
    public int ascent() {
        return text.ascent();
    }

    @Override
    public int descent() {
        return text.descent();
    }

    @Override
    public int stringWidth(String string) {
        return string.isEmpty() ? 0 : text.width(string);
    }

    @Override
    public void drawString(String string, int x, int baseline, int argb) {
        if (string.isEmpty()) {
            return;
        }
        var line = text.draw(string);
        painter.mask(line.covered(), line.width(), line.height(), x - line.left(), baseline - line.baseline(), argb);
    }

    @Override
    public int[] premultiplied() {
        var out = image.argb().clone();
        for (var i = 0; i < out.length; i++) {
            var a = out[i] >>> 24;
            if (a != 0xFF) {
                out[i] = a << 24 | times(out[i] >> 16, a) << 16 | times(out[i] >> 8, a) << 8 | times(out[i], a);
            }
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
