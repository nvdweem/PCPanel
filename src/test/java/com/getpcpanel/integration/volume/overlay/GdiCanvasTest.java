package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.getpcpanel.util.image.ArgbImage;
import com.sun.jna.Memory;

/** What the overlay needs of GDI+: shapes that cover the pixels asked for, scaled images, text and the font list. */
@EnabledOnOs(value = OS.WINDOWS, disabledReason = "GDI+ is part of Windows")
class GdiCanvasTest {
    private static final int RED = 0xFFFF0000;

    @Test
    void aRectangleCoversThePixelsBetweenItsEdges() {
        try (var canvas = new GdiCanvas(10, 10)) {
            canvas.fillRoundRect(2, 3, 4, 5, 0, RED);
            var image = canvas.toImage();
            assertEquals(RED, image.getRGB(2, 3), "its first pixel");
            assertEquals(RED, image.getRGB(5, 7), "its last pixel");
            assertEquals(0, image.getRGB(1, 3), "left of it");
            assertEquals(0, image.getRGB(6, 7), "right of it");
            assertEquals(0, image.getRGB(2, 8), "below it");
        }
    }

    @Test
    void roundedCornersAreCutAndTheMiddleStays() {
        try (var canvas = new GdiCanvas(20, 20)) {
            canvas.fillRoundRect(0, 0, 20, 20, 20, RED);
            var image = canvas.toImage();
            assertEquals(0, image.getRGB(0, 0));
            assertEquals(0, image.getRGB(19, 19));
            assertEquals(RED, image.getRGB(10, 10));
            assertEquals(RED, image.getRGB(10, 1), "the circle reaches the edge at its middle");
        }
    }

    @Test
    void aGradientRunsFromOneColourToTheOther() {
        try (var canvas = new GdiCanvas(100, 4)) {
            canvas.fillRoundRect(0, 0, 100, 4, 0, 0, 0, 0xFF000000, 100, 0, 0xFFFFFFFF);
            var image = canvas.toImage();
            assertTrue((image.getRGB(1, 1) & 0xFF) < 16, "dark at the start");
            assertTrue((image.getRGB(98, 1) & 0xFF) > 239, "light at the end");
            assertTrue((image.getRGB(30, 1) & 0xFF) < (image.getRGB(70, 1) & 0xFF), "lighter along the way");
        }
    }

    @Test
    void aClipLimitsWhatIsDrawn() {
        try (var canvas = new GdiCanvas(10, 10)) {
            canvas.clip(0, 0, 5, 10);
            canvas.fillRoundRect(0, 0, 10, 10, 0, RED);
            canvas.resetClip();
            var image = canvas.toImage();
            assertEquals(RED, image.getRGB(4, 5));
            assertEquals(0, image.getRGB(5, 5));
        }
    }

    @Test
    void translucentPixelsComeBackWithTheirOwnColour() {
        try (var canvas = new GdiCanvas(4, 4)) {
            canvas.fillRoundRect(0, 0, 4, 4, 0, 0x80FF8000);
            var pixel = canvas.toImage().getRGB(1, 1);
            assertEquals(0x80, pixel >>> 24);
            assertEquals(0xFF, pixel >> 16 & 0xFF, 2);
            assertEquals(0x80, pixel >> 8 & 0xFF, 2);
            assertEquals(0x00, pixel & 0xFF, 2);
        }
    }

    @Test
    void theLayeredWindowGetsPremultipliedBgraRows() {
        try (var canvas = new GdiCanvas(2, 2); var destination = new Memory(16)) {
            canvas.fillRoundRect(0, 0, 1, 1, 0, 0x80FF0000);
            canvas.fillRoundRect(1, 1, 1, 1, 0, 0xFF0000FF);
            canvas.copyPremultipliedTo(destination);
            assertEquals(0x80, destination.getByte(3) & 0xFF, "first pixel: alpha");
            assertEquals(0x80, destination.getByte(2) & 0xFF, 1, "first pixel: red, scaled by its alpha");
            assertEquals(0, destination.getInt(4), "second pixel: nothing drawn");
            assertEquals(0xFF0000FF, destination.getInt(12), "last pixel: opaque blue, in the bottom row");
        }
    }

    @Test
    void anImageIsScaledToItsRectangle() {
        var source = new ArgbImage(2, 2);
        Arrays.fill(source.argb(), RED);
        try (var canvas = new GdiCanvas(12, 12)) {
            canvas.drawImage(source, 2, 2, 8, 8);
            var image = canvas.toImage();
            assertEquals(RED, image.getRGB(2, 2), "solid up to its edge");
            assertEquals(RED, image.getRGB(9, 9));
            assertEquals(0, image.getRGB(1, 1));
            assertEquals(0, image.getRGB(10, 10));
        }
    }

    @Test
    void textIsDrawnAboveItsBaselineAndAsWideAsMeasured() {
        try (var canvas = new GdiCanvas(200, 40)) {
            canvas.setFont("Segoe UI", true, 20);
            assertTrue(canvas.ascent() > canvas.descent() && canvas.descent() > 0, "ascent " + canvas.ascent() + ", descent " + canvas.descent());
            var width = canvas.stringWidth("100%");
            assertTrue(width > 20 && width < 80, "width " + width);
            assertTrue(canvas.stringWidth("100% and more") > width);

            canvas.drawString("100%", 10, 30, 0xFFFFFFFF);
            var image = canvas.toImage();
            assertTrue(inked(image, 10, 30 - canvas.ascent(), 10 + width, 30), "the text is where it was put");
            assertFalse(inked(image, 0, 0, 200, 30 - canvas.ascent() - 1), "nothing above the ascent");
            assertFalse(inked(image, 10 + width + 2, 0, 200, 40), "nothing past the measured width");
            assertFalse(inked(image, 0, 0, 8, 40), "nothing before the start");
        }
    }

    @Test
    void anUnknownFontStillDrawsText() {
        try (var canvas = new GdiCanvas(100, 30)) {
            canvas.setFont("No Such Font Family", true, 16);
            canvas.drawString("abc", 5, 20, 0xFFFFFFFF);
            assertTrue(inked(canvas.toImage(), 0, 0, 100, 30));
        }
    }

    @Test
    void theInstalledFontsAreListed() {
        var fonts = GdiCanvas.fontFamilies();
        assertTrue(fonts.contains("Segoe UI"), () -> "fonts: " + fonts);
        assertTrue(fonts.contains("Arial"), () -> "fonts: " + fonts);
    }

    private static boolean inked(ArgbImage image, int left, int top, int right, int bottom) {
        for (var y = Math.max(0, top); y < Math.min(image.height(), bottom); y++) {
            for (var x = Math.max(0, left); x < Math.min(image.width(), right); x++) {
                if (image.getRGB(x, y) >>> 24 != 0) {
                    return true;
                }
            }
        }
        return false;
    }
}
