package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OverlayLookMigrationTest {
    private static Save asItCame() {
        var save = new Save();
        save.setOverlayBackgroundColor("rgba(255, 255, 255, 0.5)");
        save.setOverlayTextColor("rgba(0, 0, 0, 1)");
        save.setOverlayBarColor("rgb(0, 148, 197)");
        save.setOverlayBarBackgroundColor("rgb(249, 249, 249)");
        save.setOverlayTakeoverMarkerColor("rgb(255, 128, 0)");
        save.setOverlayWindowCornerRounding(0);
        save.setOverlayBarHeight(18);
        save.setOverlayBarCornerRounding(0);
        save.setOverlayKnobSize(24);
        save.setOverlayFontBold(true);
        return save;
    }

    @Test
    void anUntouchedLookBecomesTheDefault() {
        var save = asItCame();
        assertTrue(OverlayLookMigration.apply(save));
        assertEquals(new Save(), save);
        assertFalse(OverlayLookMigration.apply(save), "only once");
    }

    @Test
    void chosenColorsStayWhileTheShapeMoves() {
        var save = asItCame();
        save.setOverlayBackgroundColor("#ffc476cd");
        assertTrue(OverlayLookMigration.apply(save));
        assertEquals("#ffc476cd", save.getOverlayBackgroundColor());
        assertEquals("rgba(0, 0, 0, 1)", save.getOverlayTextColor());
        assertEquals(Save.DEFAULT_OVERLAY_BAR_HEIGHT, save.getOverlayBarHeight());
    }

    @Test
    void aChosenShapeStaysWhileTheColorsMove() {
        var save = asItCame();
        save.setOverlayBarHeight(30);
        assertTrue(OverlayLookMigration.apply(save));
        assertEquals(30, save.getOverlayBarHeight());
        assertTrue(save.isOverlayFontBold());
        assertEquals(0, save.getOverlayWindowCornerRounding());
        assertEquals(Save.DEFAULT_OVERLAY_BG_COLOR, save.getOverlayBackgroundColor());
    }
}
