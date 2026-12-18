package com.getpcpanel.util.tray.wayland;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import org.junit.jupiter.api.Test;

import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngDecoder;

class WaylandTrayIconTest {
    /**
     * The tray pixmap is generated from app-icon.png by packaging/make-icon-assets.py, and an icon change that skips
     * the script leaves the Linux tray showing the old artwork (#181). Compares the largest frame with app-icon.png
     * box-filtered down to the same size: resampling differences stay well below the threshold, other artwork does not.
     */
    @Test
    void pixmapMatchesTheAppIcon() throws IOException {
        var frames = WaylandTrayIcon.pixmap();
        assertFalse(frames.isEmpty(), "tray-icon.argb is missing or unreadable");
        var largest = frames.stream().max(Comparator.comparingInt(IconPixmap::getWidth)).orElseThrow();
        var size = largest.getWidth();

        var source = PngDecoder.decode(Files.readAllBytes(Path.of("packaging/icons/app-icon.png")));
        assertNotNull(source, "app-icon.png is not a PNG the decoder reads");
        var factor = source.width() / size;
        assertEquals(source.width(), factor * size, "app-icon.png is not a whole multiple of the largest frame");
        assertEquals(source.width(), source.height(), "app-icon.png is not square");

        var data = largest.getData();
        long difference = 0;
        for (var y = 0; y < size; y++) {
            for (var x = 0; x < size; x++) {
                var expected = average(source, x * factor, y * factor, factor);
                var i = (y * size + x) * 4;
                for (var channel = 0; channel < 4; channel++) {
                    difference += Math.abs(expected[channel] - (data[i + channel] & 0xFF));
                }
            }
        }
        var mean = (double) difference / (size * size * 4);
        assertTrue(mean < 8, () -> "tray-icon.argb differs from app-icon.png (mean channel difference " + mean
                + "); run packaging/make-icon-assets.py");
    }

    /** The A, R, G and B averages of a {@code factor} x {@code factor} block, color weighted by alpha. */
    private static int[] average(ArgbImage image, int left, int top, int factor) {
        long a = 0, r = 0, g = 0, b = 0;
        for (var y = top; y < top + factor; y++) {
            for (var x = left; x < left + factor; x++) {
                var argb = image.getRGB(x, y);
                var alpha = argb >>> 24;
                a += alpha;
                r += (argb >> 16 & 0xFF) * alpha;
                g += (argb >> 8 & 0xFF) * alpha;
                b += (argb & 0xFF) * alpha;
            }
        }
        if (a == 0) {
            return new int[4];
        }
        return new int[] { (int) (a / (factor * factor)), (int) (r / a), (int) (g / a), (int) (b / a) };
    }
}
