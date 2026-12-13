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
}
