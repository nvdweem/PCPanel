package com.getpcpanel.profile;

import java.util.Objects;

import com.getpcpanel.integration.volume.overlay.OverlayTheme;

/**
 * Gives an overlay that still has the look versions up to 2.6 came with the current default look. The colors and the
 * shape count apart, each only when all of it is as it came: what someone chose stays. The
 * bold text goes with a look that is as it came altogether.
 *
 * <p>An overlay from before it could be light goes along with PCPanel's window when its colors are the default ones, and
 * otherwise stays dark, which is what its own colors are kept as.
 */
final class OverlayLookMigration {
    private static final String BACKGROUND = "rgba(255, 255, 255, 0.5)";
    private static final String TEXT = "rgba(0, 0, 0, 1)";
    private static final String BAR = "rgb(0, 148, 197)";
    private static final String BAR_BACKGROUND = "rgb(249, 249, 249)";
    private static final String MARKER = "rgb(255, 128, 0)";
    private static final int BAR_HEIGHT = 18;
    private static final int KNOB_SIZE = 24;

    private OverlayLookMigration() {
    }

    /** Whether it changed something. */
    static boolean apply(Save save) {
        var colors = hasOldColors(save);
        if (colors) {
            save.setOverlayBackgroundColor(Save.DEFAULT_OVERLAY_BG_COLOR);
            save.setOverlayTextColor(Save.DEFAULT_OVERLAY_TEXT_COLOR);
            save.setOverlayBarColor(Save.DEFAULT_OVERLAY_BAR_COLOR);
            save.setOverlayBarBackgroundColor(Save.DEFAULT_OVERLAY_BAR_BACKGROUND_COLOR);
            if (MARKER.equals(save.getOverlayTakeoverMarkerColor())) {
                save.setOverlayTakeoverMarkerColor(Save.DEFAULT_OVERLAY_TAKEOVER_MARKER_COLOR);
            }
        }
        var shape = hasOldShape(save);
        if (shape) {
            save.setOverlayWindowCornerRounding(Save.DEFAULT_OVERLAY_WINDOW_ROUNDING);
            save.setOverlayBarHeight(Save.DEFAULT_OVERLAY_BAR_HEIGHT);
            save.setOverlayBarCornerRounding(Save.DEFAULT_OVERLAY_BAR_ROUNDING);
            save.setOverlayKnobSize(Save.DEFAULT_OVERLAY_KNOB_SIZE);
        }
        if (colors && shape) {
            save.setOverlayFontBold(false);
        }
        var theme = !save.hasOverlayTheme();
        if (theme) {
            save.setOverlayTheme(hasDefaultColors(save) ? OverlayTheme.PCPANEL : OverlayTheme.DARK);
        }
        return colors || shape || theme;
    }

    private static boolean hasOldColors(Save save) {
        return Objects.equals(save.getOverlayBackgroundColor(), BACKGROUND)
                && Objects.equals(save.getOverlayTextColor(), TEXT)
                && Objects.equals(save.getOverlayBarColor(), BAR)
                && Objects.equals(save.getOverlayBarBackgroundColor(), BAR_BACKGROUND);
    }

    private static boolean hasDefaultColors(Save save) {
        return Objects.equals(save.getOverlayBackgroundColor(), Save.DEFAULT_OVERLAY_BG_COLOR)
                && Objects.equals(save.getOverlayTextColor(), Save.DEFAULT_OVERLAY_TEXT_COLOR)
                && Objects.equals(save.getOverlayBarColor(), Save.DEFAULT_OVERLAY_BAR_COLOR)
                && Objects.equals(save.getOverlayBarBackgroundColor(), Save.DEFAULT_OVERLAY_BAR_BACKGROUND_COLOR);
    }

    private static boolean hasOldShape(Save save) {
        var knob = save.getOverlayKnobSize();
        return save.getOverlayWindowCornerRounding() == 0
                && save.getOverlayBarHeight() == BAR_HEIGHT
                && save.getOverlayBarCornerRounding() == 0
                && (knob == KNOB_SIZE || knob == Save.DEFAULT_OVERLAY_KNOB_SIZE); // 2.1 had no knob to set
    }
}
