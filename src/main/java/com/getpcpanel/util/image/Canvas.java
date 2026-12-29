package com.getpcpanel.util.image;

/**
 * A surface of {@link #width()} by {@link #height()} pixels to draw a picture on: {@code GdiCanvas} on Windows, else
 * {@link PaintedCanvas}. Coordinates are in pixels with the origin at the top left, colors {@code 0xAARRGGBB} with straight
 * alpha. A canvas can hold more pixels than that, for a sharp picture on a screen that has several to a unit: everything
 * is then still measured in units, and only {@link #premultiplied()} and {@link #toImage()} give the pixels. A canvas belongs to the thread that uses it and is closed after use.
 */
public interface Canvas extends AutoCloseable {
    int width();

    int height();

    /** How many pixels wide {@link #premultiplied()} and {@link #toImage()} are. */
    default int pixelWidth() {
        return width();
    }

    default int pixelHeight() {
        return height();
    }

    /** A rectangle whose corners are rounded by a circle {@code arc} wide. */
    void fillRoundRect(float x, float y, float w, float h, float arc, int argb);

    /** The same, filled with a color running from one point to another. */
    void fillRoundRect(float x, float y, float w, float h, float arc, float x1, float y1, int argb1, float x2, float y2, int argb2);

    /** A circle in the square at {@code x}, {@code y}. */
    void fillCircle(float x, float y, float size, int argb);

    /** Limits what is drawn next to a rectangle, until {@link #resetClip}. */
    void clip(float x, float y, float w, float h);

    void resetClip();

    /** Draws an image scaled to the given rectangle. */
    void drawImage(ArgbImage image, int x, int y, int w, int h);

    /** The font for the text measured and drawn next, {@code size} pixels high; the system's own when {@code family} is not installed. */
    void setFont(String family, boolean bold, int size);

    /** How far the font reaches above the baseline, in pixels. */
    int ascent();

    /** How far the font reaches below the baseline, in pixels. */
    int descent();

    int stringWidth(String text);

    /** Draws text starting at {@code x} with its baseline at {@code baseline}. */
    void drawString(String text, int x, int baseline, int argb);

    /** What was drawn as {@code 0xAARRGGBB} with premultiplied alpha, row by row from the top: what windows with transparency take. */
    int[] premultiplied();

    /** What was drawn, as an image with straight alpha. */
    ArgbImage toImage();

    @Override
    void close();
}
