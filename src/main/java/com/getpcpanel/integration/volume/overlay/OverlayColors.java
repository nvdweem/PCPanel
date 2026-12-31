package com.getpcpanel.integration.volume.overlay;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.os.SystemTheme;

/**
 * The colors the overlay has now: those set for light or those set for dark, as {@code 0xAARRGGBB}.
 *
 * @param light  whether they are the light ones, which what is drawn in fixed colors goes along with
 * @param marker the line where a control waiting for soft takeover takes over
 */
record OverlayColors(boolean light, int background, int text, int bar, int track, int marker) {
    /** Around a light on a light background, so that a white or yellow one shows. */
    static final int EDGE = 0x4D0F141E;

    /** Those of the overlay's bar. */
    static OverlayColors of(Save save) {
        return of(save, save.getOverlayTheme());
    }

    /** Those of what the controls do, which has a theme of its own. */
    static OverlayColors ofControls(Save save) {
        return of(save, save.getOverlayControlsTheme());
    }

    private static OverlayColors of(Save save, OverlayTheme theme) {
        return isLight(save, theme)
                ? new OverlayColors(true,
                        parse(save.getOverlayLightBackgroundColor(), Save.DEFAULT_OVERLAY_LIGHT_BG_COLOR),
                        parse(save.getOverlayLightTextColor(), Save.DEFAULT_OVERLAY_LIGHT_TEXT_COLOR),
                        parse(save.getOverlayLightBarColor(), Save.DEFAULT_OVERLAY_BAR_COLOR),
                        parse(save.getOverlayLightBarBackgroundColor(), Save.DEFAULT_OVERLAY_LIGHT_BAR_BACKGROUND_COLOR),
                        parse(save.getOverlayLightTakeoverMarkerColor(), Save.DEFAULT_OVERLAY_LIGHT_TAKEOVER_MARKER_COLOR))
                : new OverlayColors(false,
                        parse(save.getOverlayBackgroundColor(), Save.DEFAULT_OVERLAY_BG_COLOR),
                        parse(save.getOverlayTextColor(), Save.DEFAULT_OVERLAY_TEXT_COLOR),
                        parse(save.getOverlayBarColor(), Save.DEFAULT_OVERLAY_BAR_COLOR),
                        parse(save.getOverlayBarBackgroundColor(), Save.DEFAULT_OVERLAY_BAR_BACKGROUND_COLOR),
                        parse(save.getOverlayTakeoverMarkerColor(), Save.DEFAULT_OVERLAY_TAKEOVER_MARKER_COLOR));
    }

    private static boolean isLight(Save save, OverlayTheme theme) {
        return switch (theme) {
            case LIGHT -> true;
            case DARK -> false;
            case PCPANEL -> switch (save.getTheme()) {
                case LIGHT -> true;
                case DARK -> false;
                case SYSTEM -> !SystemTheme.isDark();
            };
        };
    }

    private static int parse(String color, String otherwise) {
        var parsed = OverlayRenderer.parseColor(color);
        return parsed == null ? OverlayRenderer.parseColor(otherwise, 0) : parsed;
    }
}
