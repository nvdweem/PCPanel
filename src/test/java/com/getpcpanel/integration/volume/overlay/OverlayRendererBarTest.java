package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.gdiplus.GdiCanvas;
import com.getpcpanel.util.image.ArgbImage;

/**
 * The bar fills from its left end to its share of the whole bar; the round knob rides on the end of the fill, solid,
 * standing out above and below the bar when it is the taller of the two.
 */
@EnabledOnOs(value = OS.WINDOWS, disabledReason = "the overlay is drawn with GDI+, on Windows only")
class OverlayRendererBarTest {
    private static final int BAR_X = 10;
    private static final int BAR_WIDTH = 180;
    private static final int BAR_Y = 10; // the default bar is 10 px high: y 10..19
    private static final int MID = BAR_Y + 5;

    /** The renderer's bar drawn at its usual place on a 200 x 30 image. */
    private static ArgbImage drawBar(OverlayRenderer renderer, boolean antialias) {
        try (var canvas = new GdiCanvas(200, 30)) {
            canvas.antialias(antialias);
            renderer.drawBar(canvas, BAR_X, BAR_Y, BAR_WIDTH);
            return canvas.toImage();
        }
    }

    private static ArgbImage bar(int percent) {
        var renderer = new OverlayRenderer();
        renderer.setValue(percent);
        return drawBar(renderer, false);
    }

    private static int alpha(int argb) {
        return argb >>> 24;
    }

    @Test
    void theThumbIsCentredOnTheEndOfTheFill() {
        var image = bar(50); // fill ends at x = 100
        assertEquals(image.getRGB(97, MID), image.getRGB(103, MID), "the thumb spans both sides of the fill's end");
        assertEquals(0xFF, alpha(image.getRGB(103, MID)), "solid, not the see-through track");
        assertEquals(image.getRGB(98, MID), image.getRGB(100, MID), "one color across it: the fill does not show through");
    }

    @Test
    void theKnobStaysWithinTheBarAtBothEnds() {
        var full = bar(100); // 14 wide, up to the bar's end at x = 190
        assertEquals(full.getRGB(BAR_X + BAR_WIDTH - 3, MID), full.getRGB(BAR_X + BAR_WIDTH - 11, MID), "against the end");
        assertEquals(0, alpha(full.getRGB(BAR_X + BAR_WIDTH + 1, MID)), "nothing past the end");

        var empty = bar(0); // from the bar's start at x = 10
        assertEquals(empty.getRGB(BAR_X + 3, MID), empty.getRGB(BAR_X + 11, MID), "against the start");
        assertEquals(0, alpha(empty.getRGB(BAR_X - 2, MID)), "nothing before the start");
    }

    @Test
    void theThumbStandsOutAboveAndBelowTheBar() {
        var image = bar(50);
        assertEquals(0xFF, alpha(image.getRGB(100, BAR_Y - 1)));
        assertEquals(0xFF, alpha(image.getRGB(100, BAR_Y + 10)));
    }

    @Test
    void withoutAKnobTheFillSpansTheBar() {
        var save = new Save();
        save.setOverlayBarHeight(10);
        save.setOverlayKnobSize(0);
        var renderer = new OverlayRenderer();
        renderer.setStyles(save);
        renderer.setValue(50);
        var image = drawBar(renderer, true);
        assertEquals(0, alpha(image.getRGB(100, BAR_Y - 1)), "nothing above the bar");
        assertNotEquals(image.getRGB(BAR_X + 85, MID), image.getRGB(BAR_X + 95, MID), "the fill ends at half the bar");
    }

    /** A bar at {@code percent} with no knob, a green takeover line {@code markerWidth} wide at {@code marker}. */
    private static ArgbImage marked(int percent, int marker, int markerWidth) {
        var save = new Save();
        save.setOverlayBarHeight(10);
        save.setOverlayKnobSize(0);
        save.setOverlayTakeoverMarkerWidth(markerWidth);
        save.setOverlayTakeoverMarkerColor("#00FF00");
        var renderer = new OverlayRenderer();
        renderer.setStyles(save);
        renderer.setValue(percent);
        renderer.setMarker(marker);
        return drawBar(renderer, false);
    }

    @Test
    void theTakeoverLineMarksItsPointOnTheBar() {
        var image = marked(20, 60, 4); // the line is centered on x = 10 + 180 * 0.6 = 118
        assertEquals(0xFF00FF00, image.getRGB(118, MID), "the line");
        assertEquals(0xFF00FF00, image.getRGB(117, BAR_Y), "across the bar's height");
        assertNotEquals(0xFF00FF00, image.getRGB(125, MID), "only that wide");
        assertNotEquals(0xFF00FF00, image.getRGB(BAR_X + 10, MID), "the fill is not the line");
    }

    /** A green takeover line at 60% (x = 118) with the given look, on a 10 px bar without a knob. */
    private static ArgbImage shaped(int width, int height, int rounding) {
        var save = new Save();
        save.setOverlayBarHeight(10);
        save.setOverlayKnobSize(0);
        save.setOverlayTakeoverMarkerWidth(width);
        save.setOverlayTakeoverMarkerHeight(height);
        save.setOverlayTakeoverMarkerRounding(rounding);
        save.setOverlayTakeoverMarkerColor("#00FF00");
        var renderer = new OverlayRenderer();
        renderer.setStyles(save);
        renderer.setValue(20);
        renderer.setMarker(60);
        return drawBar(renderer, false);
    }

    @Test
    void theTakeoverLineHasItsOwnHeightCentredOnTheBar() {
        var short_ = shaped(4, 6, 0); // y 12..17
        assertEquals(0xFF00FF00, short_.getRGB(118, MID));
        assertNotEquals(0xFF00FF00, short_.getRGB(118, BAR_Y), "shorter than the bar");

        var tall = shaped(4, 20, 0); // y 5..24
        assertEquals(0xFF00FF00, tall.getRGB(118, BAR_Y - 4), "above the bar");
        assertEquals(0xFF00FF00, tall.getRGB(118, BAR_Y + 13), "below the bar");
    }

    @Test
    void theTakeoverLineCanBeRounded() {
        // A 8x20 line at x 114..121, y 5..24.
        assertEquals(0xFF00FF00, shaped(8, 20, 0).getRGB(114, 5), "square: the corner is filled");
        assertNotEquals(0xFF00FF00, shaped(8, 20, 8).getRGB(114, 5), "rounded: the corner is cut");
        assertEquals(0xFF00FF00, shaped(8, 20, 8).getRGB(117, 15), "the middle stays");
    }

    @Test
    void aTallTakeoverLineMakesRoomInTheWindow() {
        var save = new Save();
        save.setOverlayShowAppName(false);
        save.setOverlayKnobSize(0);
        save.setOverlayTakeoverMarkerHeight(60);
        var withoutTakeover = new OverlayRenderer().setStyles(save);
        save.setSoftTakeoverSliders(true);
        var withTakeover = new OverlayRenderer().setStyles(save);
        assertEquals(true, withTakeover > withoutTakeover, withoutTakeover + " -> " + withTakeover);
    }

    @Test
    void noTakeoverLineAtWidthZeroOrWithoutATakeover() {
        assertNotEquals(0xFF00FF00, marked(20, 60, 0).getRGB(118, MID), "width 0 hides it");
        assertNotEquals(0xFF00FF00, marked(20, -1, 4).getRGB(118, MID), "no takeover, no line");
    }

    /** A whole overlay with a red bar and knob, a 4 px padding and a knob much wider than that. */
    private static ArgbImage overlay(boolean showAppName, boolean showNumber, int percent) {
        var save = new Save();
        save.setOverlayShowAppName(showAppName);
        save.setOverlayShowNumber(showNumber);
        save.setOverlayShowIcon(false);
        save.setOverlayContentPadding(4);
        save.setOverlayKnobSize(24);
        save.setOverlayBarColor("#FF0000");
        save.setOverlayBarBackgroundColor("#FF0000");
        save.setOverlayBackgroundColor("#000000");
        save.setOverlayWindowCornerRounding(0);
        var renderer = new OverlayRenderer();
        var h = renderer.setStyles(save);
        renderer.setValue(percent);
        try (var canvas = new GdiCanvas(renderer.width(), h)) {
            renderer.render(canvas);
            return canvas.toImage();
        }
    }

    /** Whether any pixel within {@code pad} of the image's edges is reddish: the bar or knob (text and gloss are gray). */
    private static boolean redNearTheEdge(ArgbImage image, int pad) {
        for (var y = 0; y < image.height(); y++) {
            for (var x = 0; x < image.width(); x++) {
                var nearEdge = x < pad || y < pad || x >= image.width() - pad || y >= image.height() - pad;
                var rgb = image.getRGB(x, y);
                if (nearEdge && ((rgb >> 16) & 0xFF) > ((rgb >> 8) & 0xFF) + 16) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void withoutALevelThereIsNoBar() {
        for (var showAppName : new boolean[]{true, false}) {
            assertEquals(true, redNearTheEdge(overlay(showAppName, true, 0), 400), "a level of 0% has a bar");
            assertEquals(false, redNearTheEdge(overlay(showAppName, true, -1), 400), "no level, no bar");
        }
    }

    @Test
    void theKnobKeepsThePaddingAtBothEnds() {
        for (var showAppName : new boolean[]{true, false}) {
            for (var showNumber : new boolean[]{true, false}) {
                for (var percent : new int[]{0, 100}) {
                    assertEquals(false, redNearTheEdge(overlay(showAppName, showNumber, percent), 4),
                            "name " + showAppName + ", number " + showNumber + ", at " + percent + "%");
                }
            }
        }
    }

    private static ArgbImage styled(int barRounding, int knob, int percent) {
        var save = new Save();
        save.setOverlayBarHeight(10);
        save.setOverlayBarCornerRounding(barRounding);
        save.setOverlayKnobSize(knob);
        var renderer = new OverlayRenderer();
        renderer.setStyles(save);
        renderer.setValue(percent);
        return drawBar(renderer, true);
    }

    /** The track's own color, from the middle of an empty square bar. */
    private static int track() {
        return styled(0, 0, 0).getRGB(BAR_X + BAR_WIDTH / 2, MID);
    }

    @Test
    void aFullSquareBarIsFilledToItsCorners() {
        var image = styled(0, 14, 100);
        var end = BAR_X + BAR_WIDTH - 1;
        assertNotEquals(track(), image.getRGB(end, BAR_Y), "top-right corner: fill, not track");
        assertNotEquals(track(), image.getRGB(end, BAR_Y + 9), "bottom-right corner");
    }

    @Test
    void noTrackShowsBesideAKnobAsTallAsTheBar() {
        var image = styled(10, 10, 100); // knob = bar height = rounding
        var knobLeft = BAR_X + BAR_WIDTH - 10;
        assertNotEquals(track(), image.getRGB(knobLeft, BAR_Y + 1), "where the knob's circle leaves the corner open: fill");
        assertNotEquals(track(), image.getRGB(knobLeft - 1, BAR_Y), "left of the knob: fill");
    }

    @Test
    void anEmptyBarShowsNoFill() {
        var image = styled(0, 14, 0);
        assertEquals(track(), image.getRGB(BAR_X + 20, BAR_Y), "track right beside the knob");
        assertEquals(track(), image.getRGB(BAR_X + BAR_WIDTH - 1, BAR_Y));
    }

    @Test
    void theFillFollowsTheLevelExactly() {
        var image = styled(0, 0, 50); // no knob in the way: fill ends at x = 100
        assertNotEquals(track(), image.getRGB(98, BAR_Y));
        assertEquals(track(), image.getRGB(102, BAR_Y));
    }
}
