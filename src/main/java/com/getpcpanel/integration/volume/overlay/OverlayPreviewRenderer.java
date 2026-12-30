package com.getpcpanel.integration.volume.overlay;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngEncoder;
import com.getpcpanel.util.image.SystemCanvas;
import com.sun.jna.Platform;

import lombok.extern.log4j.Log4j2;

/**
 * Renders the <em>real</em> overlay (the same {@link OverlayRenderer} the on-screen overlay uses) to a
 * PNG, so the settings page can show a pixel-identical preview instead of a hand-maintained CSS mock
 * that can drift from the actual rendering.
 */
@Log4j2
public final class OverlayPreviewRenderer {
    private OverlayPreviewRenderer() {
    }

    /** With {@code scale} pixels to a unit, for a screen that shows it that way; null when it can't be drawn. */
    @Nullable
    public static byte[] renderPng(Save save, int valuePercent, String name, float scale) {
        try {
            var renderer = new OverlayRenderer();
            var h = renderer.setStyles(save);
            var w = renderer.width();
            renderer.setValue(valuePercent);
            renderer.setName(name);
            // With soft takeover on, show its marker line too, a little past the level, so its look can be set here.
            if (save.isSoftTakeoverKnobs() || save.isSoftTakeoverSliders()) {
                renderer.setMarker(Math.min(100, valuePercent + 20));
            }
            renderer.setIcon(sampleIcon(save.getOverlayIconSize()));

            try (var canvas = SystemCanvas.create(w, h, Platform.isWindows() ? 1 : Math.clamp(scale, 1, 4))) {
                renderer.render(canvas);
                return PngEncoder.encode(canvas.toImage());
            }
        } catch (Throwable t) {
            log.warn("Overlay preview render failed", t);
            return null;
        }
    }

    /** The installed font families, sorted: the ones the overlay can draw with. */
    public static List<String> fontFamilies() {
        return SystemCanvas.fontFamilies();
    }

    /** A clearly-visible rounded-square stand-in for the app icon, sized like the real one. */
    @Nullable
    private static ArgbImage sampleIcon(int size) {
        if (size <= 0) {
            return null;
        }
        try (var canvas = SystemCanvas.create(size, size)) {
            var arc = Math.max(4, size / 4);
            canvas.fillRoundRect(0, 0, size, size, arc, OverlayRenderer.argb(120, 170, 235, 255));
            // a small inner glyph so it reads as an icon
            var inset = Math.max(2, size / 4);
            canvas.fillCircle(inset, inset, size - 2 * inset, OverlayRenderer.argb(255, 255, 255, 220));
            return canvas.toImage();
        }
    }
}
