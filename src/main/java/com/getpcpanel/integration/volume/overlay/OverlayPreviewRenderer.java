package com.getpcpanel.integration.volume.overlay;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.gdiplus.GdiCanvas;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngEncoder;
import com.sun.jna.Platform;

import lombok.extern.log4j.Log4j2;

/**
 * Renders the <em>real</em> overlay (the same {@link OverlayRenderer} the on-screen overlay uses) to a
 * PNG, so the settings page can show a pixel-identical preview instead of a hand-maintained CSS mock
 * that can drift from the actual rendering.
 *
 * <p>Windows only, as the overlay it previews. Returns {@code null} elsewhere (the UI falls back to its note/mock).
 */
@Log4j2
public final class OverlayPreviewRenderer {
    private OverlayPreviewRenderer() {
    }

    @Nullable
    public static byte[] renderPng(Save save, int valuePercent, String name) {
        if (!Platform.isWindows()) {
            return null;
        }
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

            try (var canvas = new GdiCanvas(w, h)) {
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
        return GdiCanvas.fontFamilies().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /** A clearly-visible rounded-square stand-in for the app icon, sized like the real one. */
    @Nullable
    private static ArgbImage sampleIcon(int size) {
        if (size <= 0) {
            return null;
        }
        try (var canvas = new GdiCanvas(size, size)) {
            var arc = Math.max(4, size / 4);
            canvas.fillRoundRect(0, 0, size, size, arc, OverlayRenderer.argb(120, 170, 235, 255));
            // a small inner glyph so it reads as an icon
            var inset = Math.max(2, size / 4);
            canvas.fillEllipse(inset, inset, size - 2 * inset, size - 2 * inset, OverlayRenderer.argb(255, 255, 255, 220));
            return canvas.toImage();
        }
    }
}
