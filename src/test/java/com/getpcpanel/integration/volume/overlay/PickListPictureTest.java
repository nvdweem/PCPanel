package com.getpcpanel.integration.volume.overlay;

import static com.getpcpanel.integration.volume.overlay.PickListPicture.HEADER;
import static com.getpcpanel.integration.volume.overlay.PickListPicture.ROW;
import static com.getpcpanel.integration.volume.overlay.PickListPicture.WIDTH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Content;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Row;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngEncoder;
import com.sun.jna.Platform;

/** What it draws is in {@code target/pick-list-render}, to look at. */
class PickListPictureTest {
    private static final Rect SCREEN = new Rect(0, 0, 1920, 1040);

    private static Content content(int count) {
        var rows = new ArrayList<Row>();
        for (var i = 0; i < count; i++) {
            rows.add(new Row(i == 3 ? "An app with a name that is much longer than there is room for in one row" : "App " + i, i % 3 == 0 ? "Playing" : i % 3 == 1 ? "Wave Link" : "", i == 1));
        }
        return new Content("Choose the app for Knob 1", "Turn the dial to move, press it to choose.", rows, 0);
    }

    private static PickListPicture picture(int count, boolean light, float scale, Rect room) {
        var save = new Save();
        save.setOverlayControlsTheme(light ? OverlayTheme.LIGHT : OverlayTheme.DARK);
        return new PickListPicture(content(count), OverlayColors.ofControls(save), "Segoe UI", 20, scale, room);
    }

    private static List<ArgbImage> icons(int count) {
        var pixels = new int[44 * 44];
        Arrays.fill(pixels, 0xFF3D8BFD);
        return new ArrayList<>(Collections.nCopies(count, new ArgbImage(44, 44, pixels)));
    }

    private static List<ArgbImage> none(int count) {
        return new ArrayList<>(Collections.nCopies(count, null));
    }

    @Test
    void drawsInBothThemes() throws Exception {
        var folder = Files.createDirectories(Path.of("target", "pick-list-render"));
        for (var light : new boolean[] { false, true }) {
            for (var scale : Platform.isWindows() ? new float[] { 1 } : new float[] { 1, 2 }) {
                var drawn = picture(20, light, scale, SCREEN).draw(3, icons(20));
                assertEquals(Math.round(WIDTH * scale), drawn.width());
                assertEquals(drawn.width() * drawn.height(), drawn.pixels().length);
                Files.write(folder.resolve((light ? "light" : "dark") + "-" + scale + ".png"), PngEncoder.encode(straight(drawn)));
            }
        }
    }

    private static ArgbImage straight(PickListPicture.Drawn drawn) {
        var pixels = drawn.pixels().clone();
        for (var i = 0; i < pixels.length; i++) {
            var alpha = pixels[i] >>> 24;
            if (alpha != 0) {
                pixels[i] = alpha << 24 | Math.min(255, (pixels[i] >> 16 & 0xFF) * 255 / alpha) << 16 | Math.min(255, (pixels[i] >> 8 & 0xFF) * 255 / alpha) << 8
                        | Math.min(255, (pixels[i] & 0xFF) * 255 / alpha);
            }
        }
        return new ArgbImage(drawn.width(), drawn.height(), pixels);
    }

    @Test
    void keepsTheHighlightInViewAndMovesNoFurtherThanThat() {
        var sut = picture(20, false, 1, SCREEN);
        sut.draw(0, none(20));
        assertEquals(0, sut.rowAt(100, HEADER));
        sut.draw(11, none(20));
        assertEquals(0, sut.rowAt(100, HEADER), "twelve fit");
        sut.draw(12, none(20));
        assertEquals(1, sut.rowAt(100, HEADER));
        sut.draw(19, none(20));
        assertEquals(8, sut.rowAt(100, HEADER));
        sut.draw(10, none(20));
        assertEquals(8, sut.rowAt(100, HEADER));
        sut.draw(0, none(20));
        assertEquals(0, sut.rowAt(100, HEADER));
    }

    @Test
    void isNoLargerThanItsRowsOrALowScreen() {
        assertTrue(picture(2, false, 1, SCREEN).draw(0, none(2)).height() < HEADER + 3 * ROW);
        assertTrue(picture(20, false, 1, new Rect(0, 0, 800, 400)).draw(0, none(20)).height() <= 320);
        assertTrue(picture(1, false, 1, new Rect(0, 0, 100, 50)).draw(0, none(1)).height() > HEADER);
    }

    @Test
    void knowsWhatIsWhere() {
        var scale = Platform.isWindows() ? 1 : 2;
        var sut = picture(3, false, scale, SCREEN);
        sut.draw(0, none(3));
        assertEquals(-1, sut.rowAt(100, HEADER * scale - 1));
        assertEquals(2, sut.rowAt(100, (HEADER + 2 * ROW + 5) * scale));
        assertEquals(-1, sut.rowAt(100, (HEADER + 3 * ROW + 2) * scale));
        assertEquals(-1, sut.rowAt(WIDTH * scale, (HEADER + 5) * scale));
        assertTrue(sut.isClose((WIDTH - 26) * scale, 26 * scale));
        assertFalse(sut.isClose(100, 26 * scale));
        assertTrue(sut.isHeader(10));
        assertFalse(sut.isHeader(-1));
    }
}
