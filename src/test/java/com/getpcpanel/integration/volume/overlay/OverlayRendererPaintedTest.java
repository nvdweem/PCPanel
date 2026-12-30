package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PaintedCanvas;
import com.getpcpanel.util.image.TextShaper;

/** The bar as the plain-Java canvas draws it, on the inside of its shapes, whose edges that canvas always smooths. */
class OverlayRendererPaintedTest {
    private static final int BAR_X = 10;
    private static final int BAR_WIDTH = 180;
    private static final int MID = 15;

    private static ArgbImage bar(int percent, int knob, int rounding) {
        var save = new Save();
        save.setOverlayBarHeight(10);
        save.setOverlayKnobSize(knob);
        save.setOverlayBarCornerRounding(rounding);
        var renderer = new OverlayRenderer();
        renderer.setStyles(save);
        renderer.setValue(percent);
        try (var canvas = new PaintedCanvas(200, 30, TextShaper.NONE)) {
            renderer.drawBar(canvas, BAR_X, 10, BAR_WIDTH);
            return canvas.toImage();
        }
    }

    @Test
    void theFillEndsAtTheLevel() {
        var track = bar(0, 0, 0).getRGB(100, MID);
        var image = bar(50, 0, 0);
        assertNotEquals(track, image.getRGB(98, MID));
        assertEquals(track, image.getRGB(102, MID));
    }

    @Test
    void theKnobRidesOnTheEndOfTheFill() {
        var image = bar(50, 14, 0);
        assertEquals(image.getRGB(97, MID), image.getRGB(103, MID));
        assertEquals(0xFF, image.getRGB(100, 9) >>> 24, "above the bar");
    }

    @Test
    void theKnobStaysWithinTheBar() {
        for (var percent : new int[]{0, 100}) {
            var image = bar(percent, 14, 0);
            assertEquals(0, image.getRGB(BAR_X - 2, MID) >>> 24, "nothing before the start at " + percent + "%");
            assertEquals(0, image.getRGB(BAR_X + BAR_WIDTH + 1, MID) >>> 24, "nothing past the end at " + percent + "%");
        }
    }

    @Test
    void aRoundingLargerThanTheBarIsAHalfCircle() {
        assertEquals(bar(50, 0, 10).getRGB(BAR_X + 1, 11), bar(50, 0, 40).getRGB(BAR_X + 1, 11));
    }
}
