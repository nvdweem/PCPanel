package com.getpcpanel.util.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.getpcpanel.util.image.Painter.Box;

/** A box that isn't turned is filled a faster way than a turned one; a full turn takes the other way to the same picture. */
class PainterTest {
    private static final int GLASS = 0x80C02040;
    private static final int[] UNDER = { 0, 0xFF336699, 0x40FFFFFF };

    private static void looksTheSame(double x, double y, double width, double height, BiConsumer<Painter, Box> draw) {
        for (var under : UNDER) {
            var upright = drawn(under, painter -> draw.accept(painter, Box.at(x, y, width, height, 0)));
            var turned = drawn(under, painter -> draw.accept(painter, Box.at(x, y, width, height, 360)));
            for (var i = 0; i < upright.length; i++) {
                for (var shift = 0; shift < 32; shift += 8) {
                    var off = Math.abs((upright[i] >>> shift & 0xFF) - (turned[i] >>> shift & 0xFF));
                    assertTrue(off <= 1, "pixel %d,%d: %08x, turned %08x".formatted(i % 40, i / 40, upright[i], turned[i]));
                }
            }
        }
    }

    private static int[] drawn(int under, Consumer<Painter> draw) {
        var image = new ArgbImage(40, 30);
        Arrays.fill(image.argb(), under);
        draw.accept(new Painter(image));
        return image.argb();
    }

    @Test
    void aBoxOfAnySizePlaceAndRounding() {
        for (var radius : new double[] { 0, 0.3, 3, 7.5, 50 }) {
            looksTheSame(2, 3, 30, 20, (painter, box) -> painter.fill(box, radius, GLASS));
            looksTheSame(2.3, 3.6, 25.5, 14.2, (painter, box) -> painter.fill(box, radius, GLASS));
            looksTheSame(-5, -4, 60, 50, (painter, box) -> painter.fill(box, radius, 0xFF102030));
            looksTheSame(9.5, 9.5, 0.6, 12, (painter, box) -> painter.fill(box, radius, GLASS));
        }
    }

    @Test
    void aColorRunningAcrossDownOrSlanting() {
        for (var radius : new double[] { 0, 6 }) {
            looksTheSame(2.3, 3.6, 25.5, 14.2, (painter, box) -> painter.fill(box, radius, 5, 0, 0xFF00AEE8, 22, 0, 0x60007BA1));
            looksTheSame(2.3, 3.6, 25.5, 14.2, (painter, box) -> painter.fill(box, radius, 0, 4, 0x3CFFFFFF, 0, 15, 0x00FFFFFF));
            looksTheSame(2.3, 3.6, 25.5, 14.2, (painter, box) -> painter.fill(box, radius, 5, 4, GLASS, 22, 15, 0xFF007BA1));
            looksTheSame(2.3, 3.6, 25.5, 14.2, (painter, box) -> painter.fill(box, radius, 5, 4, GLASS, 5, 4, 0xFF007BA1));
        }
    }

    /** A shadow starts right at the box, also on the side it is moved to, and leaves the box itself alone. */
    @Test
    void aShadowLeavesNoGapNextToItsBox() {
        var pixels = drawn(0xFFFFFFFF, painter -> painter.shadow(Box.at(10, 8, 20, 10, 0), 2, 3, 5, 0xFF000000));
        assertEquals(0xFFFFFFFF, pixels[13 * 40 + 20], "on the box");
        var below = pixels[18 * 40 + 20] & 0xFF;
        assertTrue(below < 100, "right below it " + below);
        assertTrue((pixels[22 * 40 + 20] & 0xFF) > below, "fades out");
        assertTrue((pixels[7 * 40 + 20] & 0xFF) > 200, "hardly above it");
    }

    @Test
    void onlyInsideTheClip() {
        looksTheSame(2, 3, 30, 20, (painter, box) -> {
            painter.clip(6, 5, 11, 40);
            painter.fill(box, 4, GLASS);
        });
        looksTheSame(2, 3, 30, 20, (painter, box) -> {
            painter.clip(35, 5, 3, 3);
            painter.fill(box, 4, GLASS);
        });
    }

    @Test
    void aPictureAtItsOwnSize() {
        var source = new ArgbImage(8, 6);
        for (var i = 0; i < source.argb().length; i++) {
            source.argb()[i] = i * 5 << 24 | i * 0x30507;
        }
        looksTheSame(3, 4, 8, 6, (painter, box) -> painter.picture(box, source, 0, 0, 8, 6, null));
        looksTheSame(-3, 27, 5, 4, (painter, box) -> painter.picture(box, source, 2, 1, 5, 4, null));
    }

    @Test
    void anotherColorOverTheSamePixels() {
        var image = new ArgbImage(3, 1, new int[] { 0xFF000000, 0xFF000000, 0xFFFFFFFF });
        var painter = new Painter(image);
        painter.fill(Box.at(0, 0, 3, 1, 0), 0, 0x80FFFFFF);
        painter.fill(Box.at(1, 0, 1, 1, 0), 0, 0x80FF0000);
        assertEquals(0xFF808080, image.getRGB(0, 0));
        assertEquals(0xFFBF3F3F, image.getRGB(1, 0));
        assertEquals(0xFFFFFFFF, image.getRGB(2, 0));
    }
}
