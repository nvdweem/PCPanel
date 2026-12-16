package com.getpcpanel.picker;

import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.getpcpanel.util.gdiplus.GdiCanvas;
import com.getpcpanel.util.image.ArgbImage;

/**
 * Draws the Windows picker's rows and its Cancel button with GDI+, so rounded shapes have smooth edges and text is
 * anti-aliased. Sizes are in 96-DPI pixels and multiplied by {@code scale}; colors are {@code 0xRRGGBB}.
 */
final class PickerPainter {
    private static final int ROW_INSET = 4;
    private static final int ROW_GAP = 2;
    private static final int ROW_RADIUS = 4;
    private static final int PILL_WIDTH = 3;
    private static final int PILL_HEIGHT = 16;
    private static final int TEXT_INSET = 12;
    private static final int CHECK_WIDTH = 22;
    private static final int ICON_SIZE = 20;
    private static final int ICON_GAP = 10;
    private static final int BUTTON_RADIUS = 4;
    private static final int LABEL_SIZE = 14;
    private static final int DETAIL_SIZE = 12;
    private static final int CHECK_SIZE = 12;
    private static final String ELLIPSIS = "…";
    /** The check mark in Windows' icon fonts. */
    private static final String ICON_CHECK = "";

    /** The window's colors, after the Windows 11 light and dark styles. */
    record Theme(boolean dark, int background, int text, int subtext, int selected, int border, int borderShade, int button, int buttonPressed) {
        static final Theme LIGHT = new Theme(false, 0xF3F3F3, 0x1A1A1A, 0x5D5D5D, 0xE5E5E5, 0xE5E5E5, 0xCCCCCC, 0xFBFBFB, 0xF5F5F5);
        static final Theme DARK = new Theme(true, 0x202020, 0xFFFFFF, 0xC5C5C5, 0x2D2D2D, 0x303030, 0x3A3A3A, 0x2D2D2D, 0x272727);
    }

    private final Theme theme;
    private final int accent;
    private final double scale;
    private final String textFont;
    private final String iconFont;

    /**
     * @param accent   the color marking the highlighted row and a focused button
     * @param installed whether a font family is installed, to pick Windows 11's fonts where they are present
     */
    PickerPainter(Theme theme, int accent, double scale, Predicate<String> installed) {
        this.theme = theme;
        this.accent = accent;
        this.scale = scale;
        textFont = installed.test("Segoe UI Variable Text") ? "Segoe UI Variable Text" : "Segoe UI";
        iconFont = installed.test("Segoe Fluent Icons") ? "Segoe Fluent Icons" : installed.test("Segoe MDL2 Assets") ? "Segoe MDL2 Assets" : "";
    }

    Theme theme() {
        return theme;
    }

    /**
     * One row filling the canvas: a check mark when the row is already chosen, its icon (the column stays when it has
     * none, so the labels line up), its label and its note on the right. The highlighted row is a rounded fill with a short accent bar on its left, as in Windows 11's
     * own lists.
     */
    void paintRow(GdiCanvas canvas, PickerModel.Item item, boolean highlighted, @Nullable ArgbImage icon) {
        var w = canvas.width();
        var h = canvas.height();
        canvas.fillRoundRect(0, 0, w, h, 0, argb(theme.background()));
        var inset = px(ROW_INSET);
        if (highlighted) {
            var gap = px(ROW_GAP) / 2f;
            canvas.fillRoundRect(inset, gap, w - 2f * inset, h - 2 * gap, 2 * px(ROW_RADIUS), argb(theme.selected()));
            var pillHeight = Math.min(px(PILL_HEIGHT), h - 4 * gap);
            canvas.fillRoundRect(inset, (h - pillHeight) / 2f, px(PILL_WIDTH), pillHeight, px(PILL_WIDTH), argb(accent));
        }

        var left = inset + px(TEXT_INSET);
        var right = w - inset - px(TEXT_INSET);
        if (item.marked()) {
            if (iconFont.isEmpty()) {
                canvas.setFont(textFont, false, px(LABEL_SIZE));
                drawCentredLine(canvas, "✓", left, h, theme.text());
            } else {
                canvas.setFont(iconFont, false, px(CHECK_SIZE));
                drawCentredLine(canvas, ICON_CHECK, left, h, theme.text());
            }
        }
        left += px(CHECK_WIDTH);
        var iconSize = px(ICON_SIZE);
        if (icon != null) {
            canvas.drawImage(icon, left, (h - iconSize) / 2, iconSize, iconSize);
        }
        left += iconSize + px(ICON_GAP);

        if (!item.detail().isBlank()) {
            canvas.setFont(textFont, false, px(DETAIL_SIZE));
            var detail = ellipsize(canvas, item.detail(), Math.max(0, (right - left) / 2));
            var detailWidth = canvas.stringWidth(detail);
            drawCentredLine(canvas, detail, right - detailWidth, h, theme.subtext());
            right -= detailWidth + px(TEXT_INSET);
        }
        canvas.setFont(textFont, false, px(LABEL_SIZE));
        drawCentredLine(canvas, ellipsize(canvas, item.label(), right - left), left, h, theme.text());
    }

    /**
     * A button filling the canvas: rounded, with a one-pixel border that is a shade darker at the bottom in light mode
     * and lighter at the top in dark mode, as Windows 11's own buttons; the border is the accent when focused.
     */
    void paintButton(GdiCanvas canvas, String label, boolean pressed, boolean focused) {
        var w = canvas.width();
        var h = canvas.height();
        canvas.fillRoundRect(0, 0, w, h, 0, argb(theme.background()));
        var arc = 2 * px(BUTTON_RADIUS);
        var line = Math.max(1, px(1));
        if (focused) {
            canvas.fillRoundRect(0, 0, w, h, arc, argb(accent));
        } else {
            // The shade first, the border over it moved by a pixel: what shows of the shade is one edge.
            canvas.fillRoundRect(0, 0, w, h, arc, argb(theme.borderShade()));
            canvas.fillRoundRect(0, theme.dark() ? line : 0, w, h - line, arc, argb(theme.border()));
        }
        canvas.fillRoundRect(line, line, w - 2f * line, h - 2f * line, arc - line, argb(pressed ? theme.buttonPressed() : theme.button()));
        canvas.setFont(textFont, false, px(LABEL_SIZE));
        var text = ellipsize(canvas, label, w - 2 * px(TEXT_INSET));
        drawCentredLine(canvas, text, (w - canvas.stringWidth(text)) / 2, h, pressed ? theme.subtext() : theme.text());
    }

    /** Draws {@code text} from {@code x}, centred in height on a canvas {@code height} high. */
    private static void drawCentredLine(GdiCanvas canvas, String text, int x, int height, int rgb) {
        var baseline = (height + canvas.ascent() - canvas.descent()) / 2;
        canvas.drawString(text, x, baseline, argb(rgb));
    }

    /** {@code text}, cut short with an ellipsis when it is wider than {@code maxWidth} in the canvas's font. */
    static String ellipsize(GdiCanvas canvas, String text, int maxWidth) {
        if (canvas.stringWidth(text) <= maxWidth) {
            return text;
        }
        var end = text.length();
        while (end > 0 && canvas.stringWidth(text.substring(0, end).stripTrailing() + ELLIPSIS) > maxWidth) {
            end--;
        }
        return end == 0 ? "" : text.substring(0, end).stripTrailing() + ELLIPSIS;
    }

    private int px(int pixels) {
        return (int) Math.round(pixels * scale);
    }

    private static int argb(int rgb) {
        return 0xFF000000 | rgb;
    }
}
