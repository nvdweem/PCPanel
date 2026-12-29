package com.getpcpanel.util.image;

import java.util.List;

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
        return Platform.isWindows() ? new GdiCanvas(width, height) : new PaintedCanvas(width, height, text());
    }

    private static TextShaper text() {
        if (Platform.isLinux() && !withoutText) {
            try {
                return new PangoText();
            } catch (UnsatisfiedLinkError e) {
                withoutText = true;
                log.warn("Pictures are drawn without text: {}", e.getMessage());
            }
        }
        return TextShaper.NONE;
    }

    /** The names of the installed font families, sorted: the ones a canvas can draw with. */
    public static List<String> fontFamilies() {
        var names = Platform.isWindows() ? GdiCanvas.fontFamilies() : Platform.isLinux() ? PangoText.fontFamilies() : List.<String>of();
        return names.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }
}
