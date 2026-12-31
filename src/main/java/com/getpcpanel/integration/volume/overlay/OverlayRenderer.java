package com.getpcpanel.integration.volume.overlay;

import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.Canvas;

/**
 * Lays out and draws the volume overlay onto a {@link Canvas}, the same on every system. {@link OverlayPresenter} shows the
 * result on the screen and {@link OverlayPreviewRenderer} turns it into the settings page's preview.
 *
 * <p>Colors are {@code 0xAARRGGBB} ints with straight alpha.
 */
class OverlayRenderer {
    static final int WIDTH = 340;
    static final int DEFAULT_HEIGHT = 56;
    private static final int DEFAULT_CORNER_RADIUS = 28;
    private static final int CONTENT_PADDING = 10;
    private static final int ICON_SIZE = 36;
    private static final int DEFAULT_BAR_HEIGHT = 10;
    private static final int DEFAULT_BAR_CORNER_RADIUS = DEFAULT_BAR_HEIGHT;
    private static final int DEFAULT_KNOB_SIZE = 14;
    private static final int VALUE_GAP = 8;
    private static final Pattern RGB_PATTERN = Pattern.compile("rgba?\\(([^)]+)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLOR_COMPONENT_SEPARATOR = Pattern.compile("\\s*,\\s*");

    private static final int WHITE = 0xFFFFFF;
    private static final int DEFAULT_BG_COLOR = argb(80, 80, 90, 210);
    private static final int DEFAULT_BAR_COLOR = argb(0, 200, 230, 255);
    private static final int DEFAULT_BAR_TRACK_COLOR = argb(255, 255, 255, 50);
    private static final int DEFAULT_MARKER_COLOR = argb(255, 128, 0, 255);
    private static final int DEFAULT_TEXT_COLOR = argb(230, 230, 230, 255);

    private int value;
    /** Without a level there is no bar or number: the overlay only says what happened. */
    private boolean hasValue = true;
    @Nullable private ArgbImage icon;
    private String name = "";
    @Nullable private Integer barColorOverride;      // bar color sourced from the control's light, or null to use barColor
    private boolean showNumber = true;
    private boolean showIcon = true;
    // Showing the app name drives the whole layout: on → two rows (name + bar), off → a compact single row.
    private boolean showAppName = true;
    private boolean fontBold = true;
    private String fontFamily = "Segoe UI";
    private int textSize = Save.DEFAULT_OVERLAY_TEXT_SIZE;
    private int iconSize = ICON_SIZE;
    private int elementGap = CONTENT_PADDING;
    private int contentPadding = CONTENT_PADDING;
    private int width = WIDTH;
    private int windowCornerRadius = DEFAULT_CORNER_RADIUS;
    private int barHeight = DEFAULT_BAR_HEIGHT;
    private int barCornerRadius = DEFAULT_BAR_CORNER_RADIUS;
    private int knobSize = DEFAULT_KNOB_SIZE;
    /** Where a control waiting for soft takeover takes over, 0..100, or -1 for none; with its line's look. */
    private int marker = -1;
    private int markerWidth = Save.DEFAULT_OVERLAY_TAKEOVER_MARKER_WIDTH;
    private int markerHeight = Save.DEFAULT_OVERLAY_TAKEOVER_MARKER_HEIGHT;
    private int markerRounding;
    /** Whether a marker can show at all: soft takeover is on and the line has a width; the layout leaves room for it. */
    private boolean markerShown;
    private boolean light;
    private int markerColor = DEFAULT_MARKER_COLOR;
    private int backgroundColor = DEFAULT_BG_COLOR;
    private int barColor = DEFAULT_BAR_COLOR;
    private int barTrackColor = DEFAULT_BAR_TRACK_COLOR;
    private int textColor = DEFAULT_TEXT_COLOR;

    void setContent(OverlayContent content) {
        setValue(percent(content.value()));
        setIcon(content.icon());
        setName(content.name());
        setBarColorOverride(content.barColorCss());
        setMarker(percent(content.marker()));
    }

    private static int percent(float part) {
        return part < 0 ? -1 : Math.round(part * 100f);
    }

    /** The level, 0..100, or a negative value for none. */
    void setValue(int value) {
        hasValue = value >= 0;
        this.value = Math.clamp(value, 0, 100);
    }

    /** The soft-takeover point to mark, 0..100, or a negative value for none. */
    void setMarker(int percent) {
        this.marker = percent < 0 ? -1 : Math.clamp(percent, 0, 100);
    }

    void setIcon(@Nullable ArgbImage icon) {
        this.icon = icon;
    }

    void setName(String name) {
        this.name = name == null ? "" : name;
    }

    /**
     * Overrides the bar color with the control's current light color (a CSS/hex string), or clears the
     * override when {@code null}/blank so the configured bar color is used.
     */
    void setBarColorOverride(String css) {
        this.barColorOverride = css == null || css.isBlank() ? null : parseColor(css);
    }

    /**
     * Applies the persisted overlay styling and returns the resulting window height.
     */
    int setStyles(Save save) {
        showNumber = save.isOverlayShowNumber();
        showIcon = save.isOverlayShowIcon();
        showAppName = save.isOverlayShowAppName();
        fontBold = save.isOverlayFontBold();
        var family = save.getOverlayFontFamily();
        fontFamily = family == null || family.isBlank() ? "Segoe UI" : family;
        textSize = Math.clamp(save.getOverlayTextSize(), 6, 48);
        iconSize = Math.clamp(save.getOverlayIconSize(), 0, 96);
        elementGap = Math.max(0, save.getOverlayElementGap());
        contentPadding = Math.max(0, save.getOverlayContentPadding());
        width = Math.clamp(save.getOverlayWidth(), 120, 800);
        var colors = OverlayColors.of(save);
        light = colors.light();
        backgroundColor = colors.background();
        textColor = colors.text();
        barColor = colors.bar();
        barTrackColor = colors.track();
        markerColor = colors.marker();
        windowCornerRadius = Math.max(0, save.getOverlayWindowCornerRounding());
        barHeight = Math.max(2, save.getOverlayBarHeight());
        barCornerRadius = Math.max(0, save.getOverlayBarCornerRounding());
        knobSize = Math.max(0, save.getOverlayKnobSize());
        markerWidth = Math.max(0, save.getOverlayTakeoverMarkerWidth());
        markerHeight = Math.max(1, save.getOverlayTakeoverMarkerHeight());
        markerRounding = Math.max(0, save.getOverlayTakeoverMarkerRounding());
        markerShown = markerWidth > 0 && (save.isSoftTakeoverKnobs() || save.isSoftTakeoverSliders());
        return computeHeight();
    }

    int width() {
        return width;
    }

    int computeHeight() {
        var pad = contentPadding;
        var effIcon = showIcon ? iconSize : 0;
        if (showAppName) {
            // The thumb stands out below the bar; the padding comes below it.
            return pad + topRow() + elementGap + barHeight + thumbOverhang() + pad;
        }
        return Math.max(DEFAULT_HEIGHT, pad * 2 + Math.max(Math.max(effIcon, textSize + 4), barHeight + 2 * thumbOverhang()));
    }

    /** The two-line layout's top row: the icon (when shown) or the text, whichever is taller. */
    private int topRow() {
        return Math.max(showIcon ? iconSize : 0, textSize + 4);
    }

    /** How far the bar's knob, or the takeover marker, stands out above and below the bar (none when no taller). */
    private int thumbOverhang() {
        var tallest = Math.max(knobSize, markerShown ? markerHeight : 0);
        return Math.max(0, (tallest - barHeight + 1) / 2);
    }

    /** The bar color actually used: the control-light override when present, otherwise the configured one. */
    private int effectiveBarColor() {
        return barColorOverride != null ? barColorOverride : barColor;
    }

    private String valueLabel() {
        return value + "%";
    }

    private void applyFont(Canvas g2) {
        g2.setFont(fontFamily, fontBold, textSize);
    }

    /** Draws the overlay over the whole canvas, which is {@link #width()} by {@link #computeHeight()}. */
    void render(Canvas g2) {
        render(g2, g2.width(), g2.height());
    }

    private void render(Canvas g2, int w, int h) {
        var windowArc = Math.min(windowCornerRadius, Math.min(w, h));

        // ── Background pill + glass shimmer ──────────────────────────
        if (light) { // a thin line around it, for on a light window
            g2.fillRoundRect(0, 0, w, h, windowArc, withAlpha(OverlayColors.EDGE, alpha(backgroundColor) / 4));
            g2.fillRoundRect(1, 1, w - 2, h - 2, Math.max(0, windowArc - 2), backgroundColor);
        } else {
            g2.fillRoundRect(0, 0, w, h, windowArc, backgroundColor);
        }
        g2.fillRoundRect(0, 0, w, h / 2f, windowArc,
                0, 0, withAlpha(WHITE, alpha(backgroundColor) / 12),
                0, h / 2f, withAlpha(WHITE, 0));

        if (!hasValue) {
            renderText(g2, w, h);
        } else if (showAppName) {
            renderTwoLine(g2, w, h);
        } else {
            renderOneLine(g2, w, h);
        }
    }

    /** [icon] [name], centered in the window's height. */
    private void renderText(Canvas g2, int w, int h) {
        var x = contentPadding;
        if (showIcon && icon != null && iconSize > 0) {
            g2.drawImage(icon, x, (h - iconSize) / 2, iconSize, iconSize);
            x += iconSize + elementGap;
        }
        applyFont(g2);
        var avail = w - contentPadding - x;
        if (!name.isBlank() && avail > 4) {
            g2.drawString(ellipsize(g2, name, avail), x, (h + g2.ascent() - g2.descent()) / 2, textColor);
        }
    }

    /** [icon] [name] [percent] on the top row, full-width bar beneath. Matches the settings preview. */
    private void renderTwoLine(Canvas g2, int w, int h) {
        var pad = contentPadding;
        var topRow = topRow();
        var rowTop = pad;

        var x = pad;
        if (showIcon && icon != null && iconSize > 0) {
            g2.drawImage(icon, x, rowTop + (topRow - iconSize) / 2, iconSize, iconSize);
            x += iconSize + elementGap;
        }

        applyFont(g2);
        var textBaseline = rowTop + (topRow + g2.ascent() - g2.descent()) / 2;

        // Value label sits at the right edge.
        var valueRight = w - pad;
        var valueLeft = valueRight;
        if (showNumber) {
            var label = valueLabel();
            var lw = g2.stringWidth(label);
            valueLeft = valueRight - lw;
            g2.drawString(label, valueLeft, textBaseline, textColor);
        }

        // App name fills the space between the icon and the value, ellipsised if needed.
        if (!name.isBlank()) {
            var nameRight = (showNumber ? valueLeft - elementGap : valueRight);
            var avail = nameRight - x;
            if (avail > 4) {
                g2.drawString(ellipsize(g2, name, avail), x, textBaseline, textColor);
            }
        }

        var barY = rowTop + topRow + elementGap;
        drawBar(g2, pad, barY, w - 2 * pad);
    }

    /** [icon] [bar] [percent] on a single row (compact). */
    private void renderOneLine(Canvas g2, int w, int h) {
        var pad = contentPadding;
        var x = pad;
        if (showIcon && icon != null && iconSize > 0) {
            g2.drawImage(icon, x, (h - iconSize) / 2, iconSize, iconSize);
            x += iconSize + elementGap;
        }

        applyFont(g2);
        var valueWidth = showNumber ? g2.stringWidth("100%") : 0;
        var barEndX = w - pad - (showNumber ? valueWidth + VALUE_GAP : 0);
        var barY = (h - barHeight) / 2;
        drawBar(g2, x, barY, barEndX - x);

        if (showNumber) {
            var label = valueLabel();
            var labelX = w - pad - (valueWidth + g2.stringWidth(label)) / 2;
            var labelY = (h + g2.ascent() - g2.descent()) / 2;
            g2.drawString(label, labelX, labelY, textColor);
        }
    }

    /** Draws the progress-bar track + gradient fill + thumb at the given position/width. */
    void drawBar(Canvas g2, int x, int y, int barWidth) {
        if (barWidth <= 0) {
            return;
        }
        var barArc = Math.min(barCornerRadius, barHeight);
        var bar = effectiveBarColor();

        g2.fillRoundRect(x, y, barWidth, barHeight, barArc, barTrackColor);

        // The knob stays within the bar, whose ends line up with the icon and the number above it. The fill runs from the
        // bar's left end to the knob's center, in the bar's own outline, and at 100% to the bar's end.
        var knobAt = along(x, barWidth, knobSize, value);
        var fillEnd = value == 100 ? x + barWidth : knobAt;
        if (value > 0) {
            g2.clip(x, y, fillEnd - x, barHeight);
            g2.fillRoundRect(x, y, barWidth, barHeight, barArc, x, 0, scaleColor(bar, 1.15f), fillEnd, 0, scaleColor(bar, 0.82f));
            if (light) { // an edge, or a bar in the color of a white or yellow light can't be told from its track
                g2.fillRoundRect(x, y, barWidth, barHeight, barArc, OverlayColors.EDGE);
                g2.fillRoundRect(x + 1, y + 1, barWidth - 2, barHeight - 2, Math.max(0, barArc - 2), x, 0, scaleColor(bar, 1.15f), fillEnd, 0, scaleColor(bar, 0.92f));
            }
            g2.resetClip();
        }

        // The knob: as solid as the bar so the fill does not show through it.
        if (knobSize > 0 && light) {
            g2.fillCircle(knobAt - knobSize / 2f - 1, y + (barHeight - knobSize) / 2f - 1, knobSize + 2, OverlayColors.EDGE);
        }
        if (knobSize > 0) {
            g2.fillCircle(knobAt - knobSize / 2f, y + (barHeight - knobSize) / 2f, knobSize, withAlpha(scaleColor(bar, 1.35f), alpha(bar)));
        }

        // The soft-takeover point: a line centered on the bar, over the knob so it stays visible.
        if (marker >= 0 && markerWidth > 0) {
            var markX = Math.clamp(along(x, barWidth, knobSize, marker), x + markerWidth / 2f, Math.max(x + markerWidth / 2f, x + barWidth - markerWidth / 2f));
            var arc = Math.min(markerRounding, Math.min(markerWidth, markerHeight));
            g2.fillRoundRect(markX - markerWidth / 2f, y + (barHeight - markerHeight) / 2f, markerWidth, markerHeight, arc, markerColor);
        }
    }

    /** Where the center of a knob of {@code size} stands on a bar at {@code percent}. */
    private static float along(int x, int barWidth, int size, int percent) {
        return x + size / 2f + Math.max(0, barWidth - size) * (percent / 100f);
    }

    static String ellipsize(Canvas fm, String text, int maxWidth) {
        if (fm.stringWidth(text) <= maxWidth) {
            return text;
        }
        var ellipsis = "…";
        var end = text.length();
        while (end > 0 && fm.stringWidth(text.substring(0, end) + ellipsis) > maxWidth) {
            end--;
        }
        return end <= 0 ? ellipsis : text.substring(0, end) + ellipsis;
    }

    static int parseColor(String value, int fallback) {
        var parsed = parseColor(value);
        return parsed == null ? fallback : parsed;
    }

    /** A CSS color ({@code #rgb}, {@code #rrggbb}, either with alpha, {@code rgb()} or {@code rgba()}), or null when it is none. */
    @Nullable
    static Integer parseColor(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        try {
            var trimmed = value.trim();
            if (trimmed.startsWith("#")) {
                return parseHexColor(trimmed);
            }

            var matcher = RGB_PATTERN.matcher(trimmed);
            if (matcher.matches()) {
                var parts = COLOR_COMPONENT_SEPARATOR.split(matcher.group(1));
                if (parts.length == 3 || parts.length == 4) {
                    var red = clampChannel(Integer.parseInt(parts[0]));
                    var green = clampChannel(Integer.parseInt(parts[1]));
                    var blue = clampChannel(Integer.parseInt(parts[2]));
                    var alpha = parts.length == 4 ? parseAlpha(parts[3]) : 255;
                    return argb(red, green, blue, alpha);
                }
            }
        } catch (RuntimeException ignored) {
            // An invalid persisted value is no color.
        }

        return null;
    }

    private static int parseHexColor(String value) {
        var hex = value.substring(1);
        return switch (hex.length()) {
            case 3 -> argb(hexPair(hex, 0, 1), hexPair(hex, 1, 1), hexPair(hex, 2, 1), 255);
            case 4 -> argb(hexPair(hex, 0, 1), hexPair(hex, 1, 1), hexPair(hex, 2, 1), hexPair(hex, 3, 1));
            case 6 -> argb(hexPair(hex, 0, 2), hexPair(hex, 2, 2), hexPair(hex, 4, 2), 255);
            case 8 -> argb(hexPair(hex, 0, 2), hexPair(hex, 2, 2), hexPair(hex, 4, 2), hexPair(hex, 6, 2));
            default -> throw new IllegalArgumentException("Unsupported color format: " + value);
        };
    }

    /** One channel of a hex color: two digits, or one digit doubled ({@code #abc} is {@code #aabbcc}). */
    private static int hexPair(String hex, int start, int digits) {
        var part = hex.substring(start, start + digits);
        return Integer.parseInt(digits == 1 ? part.repeat(2) : part, 16);
    }

    private static int parseAlpha(String value) {
        var alpha = Double.parseDouble(value);
        return clampChannel(roundToInt(alpha <= 1 ? alpha * 255 : alpha));
    }

    private static int roundToInt(double value) {
        return Long.valueOf(Math.round(value)).intValue();
    }

    private static int clampChannel(int value) {
        return Math.clamp(value, 0, 255);
    }

    static int argb(int red, int green, int blue, int alpha) {
        return clampChannel(alpha) << 24 | clampChannel(red) << 16 | clampChannel(green) << 8 | clampChannel(blue);
    }

    private static int alpha(int color) {
        return color >>> 24;
    }

    private static int withAlpha(int color, int alpha) {
        return clampChannel(alpha) << 24 | color & 0xFFFFFF;
    }

    /** Darker or lighter in the same hue: what a channel can't take anymore goes towards white. */
    private static int scaleColor(int color, float factor) {
        var brightest = Math.max(1, Math.max(color >> 16 & 0xFF, Math.max(color >> 8 & 0xFF, color & 0xFF)));
        var scale = Math.min(factor, 255f / brightest);
        var white = Math.clamp(factor - scale, 0, 1);
        return argb(
                lighter((color >> 16 & 0xFF) * scale, white),
                lighter((color >> 8 & 0xFF) * scale, white),
                lighter((color & 0xFF) * scale, white),
                alpha(color));
    }

    private static int lighter(float channel, float white) {
        return Math.round(channel + (255 - channel) * white);
    }
}
