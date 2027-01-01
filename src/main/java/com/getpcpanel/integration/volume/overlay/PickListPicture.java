package com.getpcpanel.integration.volume.overlay;

import java.util.List;
import java.util.Objects;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Content;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Row;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.Canvas;
import com.getpcpanel.util.image.Shades;
import com.getpcpanel.util.image.SystemCanvas;

/**
 * The picture of a list to pick from, in the overlay's colors and font: a title, a line of help and a cross above the rows.
 * It shows as many rows as the screen has room for, and the others once the highlight gets there. Sizes are in units of the screen.
 */
final class PickListPicture {
    /** How much of the free part of the screen it takes at most. */
    private static final float MOST = 0.8f;
    private static final int MOST_ROWS = 12;
    static final int WIDTH = 440;
    private static final int PAD = 20;
    private static final int TITLE = 17;
    private static final int HINT = 13;
    private static final int LABEL = 15;
    private static final int DETAIL = 13;
    static final int HEADER = 70;
    static final int ROW = 38;
    private static final int ICON = 22;
    /** Left and right of the rows' highlight. */
    private static final int SIDE = 10;
    private static final int CHECK = 26;
    private static final int GAP = 10;
    private static final int CLOSE = 40;
    private static final String ELLIPSIS = "…";

    private final Content content;
    private final OverlayColors colors;
    private final String font;
    private final int corner;
    private final float scale;
    private final int shown;
    private final int background;
    private final int accent;
    private int first;

    /**
     * @param corner how much the overlay's corners are rounded
     * @param scale  pixels to a unit of the screen
     * @param room   the free part of the screen, in pixels
     */
    PickListPicture(Content content, OverlayColors colors, String font, int corner, float scale, Rect room) {
        this.content = content;
        this.colors = colors;
        this.font = font;
        this.corner = Math.clamp(corner, 0, 40);
        this.scale = scale;
        var fits = (int) ((MOST * room.height() / scale - HEADER - PAD) / ROW);
        shown = Math.clamp(content.rows().size(), 1, Math.clamp(fits, 1, MOST_ROWS));
        background = Math.max(colors.background() >>> 24, 0xF0) << 24 | colors.background() & 0xFFFFFF; // much to read, so hardly see-through
        accent = colors.light() ? Shades.noLighter(colors.bar() | 0xFF000000, 0.55) : colors.bar() | 0xFF000000;
    }

    /** What was drawn: premultiplied pixels, row by row. */
    record Drawn(int[] pixels, int width, int height) {
    }

    Drawn draw(int highlight, List<ArgbImage> icons) {
        first = Math.clamp(first, Math.max(0, highlight - shown + 1), Math.max(0, highlight));
        first = Math.clamp(first, 0, Math.max(0, content.rows().size() - shown));
        var height = HEADER + shown * ROW + PAD / 2;
        try (var canvas = SystemCanvas.create(WIDTH, height, scale)) {
            if (colors.light()) { // a thin line around it, for on a light window
                canvas.fillRoundRect(0, 0, WIDTH, height, corner, OverlayColors.EDGE);
                canvas.fillRoundRect(1, 1, WIDTH - 2, height - 2, Math.max(0, corner - 2), background);
            } else {
                canvas.fillRoundRect(0, 0, WIDTH, height, corner, background);
            }
            header(canvas);
            var label = PAD + CHECK + (icons.stream().anyMatch(Objects::nonNull) ? ICON + GAP : 0); // no room for icons where no row has one
            for (var i = first; i < Math.min(first + shown, content.rows().size()); i++) {
                row(canvas, content.rows().get(i), HEADER + (i - first) * ROW, i == highlight, icons.get(i), label);
            }
            if (content.rows().size() > shown) {
                scrollbar(canvas);
            }
            return new Drawn(canvas.premultiplied(), canvas.pixelWidth(), canvas.pixelHeight());
        }
    }

    private void header(Canvas canvas) {
        canvas.setFont(font, true, TITLE);
        canvas.drawString(cut(canvas, content.title(), WIDTH - PAD - CLOSE - GAP), PAD, 18 + canvas.ascent(), colors.text());
        canvas.setFont(font, false, HINT);
        canvas.drawString(cut(canvas, content.hint(), WIDTH - 2 * PAD), PAD, 41 + canvas.ascent(), faded(0.62f));
        for (var i = 0; i <= 20; i++) {
            var at = i * 0.5f;
            canvas.fillCircle(WIDTH - 31 + at, 21 + at, 1.7f, faded(0.62f));
            canvas.fillCircle(WIDTH - 21 - at, 21 + at, 1.7f, faded(0.62f));
        }
    }

    private void row(Canvas canvas, Row row, int top, boolean highlighted, @Nullable ArgbImage icon, int left) {
        if (highlighted) {
            canvas.fillRoundRect(SIDE, top + 1, WIDTH - 2 * SIDE, ROW - 2, 16, accent & 0xFFFFFF | 0x40000000);
            canvas.fillRoundRect(SIDE, top + 10, 4, ROW - 20, 4, accent);
        }
        var middle = top + ROW / 2f;
        if (row.marked()) {
            check(canvas, PAD + 5, middle);
        }
        if (icon != null) {
            canvas.drawImage(icon, PAD + CHECK, Math.round(middle - ICON / 2f), ICON, ICON);
        }
        var right = WIDTH - PAD;
        if (!row.detail().isBlank()) {
            canvas.setFont(font, false, DETAIL);
            var detail = cut(canvas, row.detail(), (right - left) / 2);
            right -= canvas.stringWidth(detail);
            canvas.drawString(detail, right, baseline(canvas, middle), faded(0.62f));
            right -= GAP;
        }
        canvas.setFont(font, highlighted, LABEL);
        canvas.drawString(cut(canvas, row.label(), right - left), left, baseline(canvas, middle), colors.text());
    }

    /** Drawn, as not every font has one. */
    private void check(Canvas canvas, float x, float middle) {
        for (var i = 0; i <= 8; i++) {
            canvas.fillCircle(x + i * 0.5f, middle + i * 0.5f, 2, accent);
        }
        for (var i = 0; i <= 14; i++) {
            canvas.fillCircle(x + 4 + i * 0.5f, middle + 4 - i * 0.6f, 2, accent);
        }
    }

    private void scrollbar(Canvas canvas) {
        var room = shown * ROW;
        var size = (float) room * shown / content.rows().size();
        var at = (room - size) * first / (content.rows().size() - shown);
        canvas.fillRoundRect(WIDTH - 7, HEADER + at, 3, size, 3, faded(0.35f));
    }

    private static int baseline(Canvas canvas, float middle) {
        return Math.round(middle + (canvas.ascent() - canvas.descent()) / 2f);
    }

    private int faded(float part) {
        return Math.round((colors.text() >>> 24) * part) << 24 | colors.text() & 0xFFFFFF;
    }

    private static String cut(Canvas canvas, String text, int room) {
        var line = text;
        while (!line.isEmpty() && canvas.stringWidth(line.equals(text) ? line : line + ELLIPSIS) > room) {
            line = StringUtils.stripEnd(line.substring(0, line.offsetByCodePoints(line.length(), -1)), null);
        }
        return line.equals(text) ? line : line + ELLIPSIS;
    }

    /** The row at a pixel of the picture, or -1. */
    int rowAt(int x, int y) {
        var row = (int) Math.floor((y / scale - HEADER) / ROW);
        return x < 0 || x >= WIDTH * scale || row < 0 || row >= shown || first + row >= content.rows().size() ? -1 : first + row;
    }

    /** Whether the cross is at a pixel of the picture. */
    boolean isClose(int x, int y) {
        return x >= (WIDTH - CLOSE) * scale && x < WIDTH * scale && y >= 0 && y < CLOSE * scale;
    }

    boolean isHeader(int y) {
        return y >= 0 && y < HEADER * scale;
    }
}
