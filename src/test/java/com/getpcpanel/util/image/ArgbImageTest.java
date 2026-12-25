package com.getpcpanel.util.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

class ArgbImageTest {
    @Test
    void anImageThatFitsStaysAsItIs() {
        var image = new ArgbImage(16, 16);
        assertSame(image, image.scaledToFit(32));
    }

    @Test
    void shrinkingKeepsTheShape() {
        var image = new ArgbImage(256, 128).scaledToFit(32);
        assertEquals(32, image.width());
        assertEquals(16, image.height());
    }

    @Test
    void transparentPixelsDoNotDarkenTheEdges() {
        // Half opaque white, half fully transparent black: the average is half-transparent white, not grey.
        var pixels = new int[4];
        Arrays.fill(pixels, 0, 2, 0xFFFFFFFF);
        var image = new ArgbImage(2, 2, pixels).scaledToFit(1);
        assertEquals(0x80FFFFFF, image.argb()[0]);
    }

    @Test
    void roundingCutsOnlyTheCorners() {
        var pixels = new int[100];
        Arrays.fill(pixels, 0xFFFF0000);
        var image = new ArgbImage(10, 10, pixels).rounded(0.3);
        assertEquals(0, image.getRGB(0, 0) >>> 24);
        assertEquals(0, image.getRGB(9, 9) >>> 24);
        assertEquals(0xFFFF0000, image.getRGB(5, 0));
        assertEquals(0xFFFF0000, image.getRGB(3, 3));
    }

    @Test
    void aFullyTransparentAreaStaysTransparent() {
        assertEquals(0, new ArgbImage(4, 4).scaledToFit(2).argb()[0]);
    }
}
