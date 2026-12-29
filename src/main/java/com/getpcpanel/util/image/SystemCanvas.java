package com.getpcpanel.util.image;

import java.util.List;

import com.getpcpanel.util.coretext.CoreText;
import com.getpcpanel.util.gdiplus.GdiCanvas;
import com.getpcpanel.util.pango.PangoText;
import com.sun.jna.Platform;

import lombok.extern.log4j.Log4j2;

/** The {@link Canvas} of the system this runs on, with its fonts. */
@Log4j2
public final class SystemCanvas {
    private static volatile boolean withoutText;

    private SystemCanvas() {
    }

    public static Canvas create(int width, int height) {
        return create(width, height, 1);
    }

    /** With {@code scale} pixels to a unit, which a canvas on Windows can't have. */
    public static Canvas create(int width, int height, float scale) {
        if (!Platform.isWindows()) {
            return new PaintedCanvas(width, height, scale, text());
        }
        if (scale != 1) {
            throw new IllegalArgumentException("No scaled canvas on Windows");
        }
        return new GdiCanvas(width, height);
    }

    private static TextShaper text() {
        if ((Platform.isLinux() || Platform.isMac()) && !withoutText) {
            try {
                return Platform.isMac() ? new CoreText() : new PangoText();
            } catch (UnsatisfiedLinkError e) {
                withoutText = true;
                log.warn("Pictures are drawn without text: {}", e.getMessage());
            }
        }
        return TextShaper.NONE;
    }

    /** The names of the installed font families, sorted: the ones a canvas can draw with. */
    public static List<String> fontFamilies() {
        var names = Platform.isWindows() ? GdiCanvas.fontFamilies()
                : Platform.isLinux() ? PangoText.fontFamilies()
                : Platform.isMac() ? CoreText.fontFamilies() : List.<String>of();
        return names.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }
}
