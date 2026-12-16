package com.getpcpanel.picker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.getpcpanel.picker.PickerPainter.Theme;
import com.getpcpanel.util.gdiplus.GdiCanvas;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngEncoder;

/**
 * Draws the Windows picker's rows and button in both themes, checks the colours where they matter, and writes the
 * result to {@code target/picker-render} so the look can be reviewed without opening a window.
 */
@EnabledOnOs(OS.WINDOWS)
class PickerPainterTest {
    private static final int WIDTH = 352;
    private static final int ROW_HEIGHT = 32;
    private static final int ACCENT = 0x0067C0;
    private static final List<PickerModel.Item> ITEMS = List.of(
            new PickerModel.Item("Spotify.exe", "Playing", true),
            new PickerModel.Item("Discord.exe", "VOICE", false),
            new PickerModel.Item("chrome.exe", "", false),
            new PickerModel.Item("A program with a name far too long to fit on one row of the picker.exe", "Playing", false),
            new PickerModel.Item("Music (Wave Link)", "Channel", true));

    @Test
    void highlightedRowIsARoundedFillWithAnAccentBar() {
        for (var theme : List.of(Theme.LIGHT, Theme.DARK)) {
            var painter = painter(theme);
            var row = render(WIDTH, ROW_HEIGHT, canvas -> painter.paintRow(canvas, ITEMS.get(1), true, null));
            // Past the accent bar, below the text: the selection fill. Its rounded corner leaves the background.
            assertEquals(theme.selected(), pixel(row, WIDTH / 2, ROW_HEIGHT - 3));
            assertEquals(theme.background(), pixel(row, 0, 0));
            assertEquals(ACCENT, pixel(row, 5, ROW_HEIGHT / 2));

            var plain = render(WIDTH, ROW_HEIGHT, canvas -> painter.paintRow(canvas, ITEMS.get(1), false, null));
            assertEquals(theme.background(), pixel(plain, WIDTH / 2, ROW_HEIGHT - 3));
        }
    }

    @Test
    void buttonHasABorderAndItsFill() {
        for (var theme : List.of(Theme.LIGHT, Theme.DARK)) {
            var painter = painter(theme);
            var button = render(96, 32, canvas -> painter.paintButton(canvas, "Cancel", false, false));
            assertEquals(theme.button(), pixel(button, 48, 2));
            var edge = pixel(button, 48, 0);
            assertTrue(edge == theme.border() || edge == theme.borderShade(), Integer.toHexString(edge));
            var focused = render(96, 32, canvas -> painter.paintButton(canvas, "Cancel", false, true));
            assertEquals(ACCENT, pixel(focused, 48, 0));
        }
    }

    @Test
    void longLabelsEndInAnEllipsis() {
        try (var canvas = new GdiCanvas(10, 10)) {
            canvas.setFont("Segoe UI", false, 14);
            assertEquals("Short", PickerPainter.ellipsize(canvas, "Short", 200));
            var cut = PickerPainter.ellipsize(canvas, ITEMS.get(3).label(), 150);
            assertTrue(cut.endsWith("…"), cut);
            assertTrue(canvas.stringWidth(cut) <= 150, cut);
        }
    }

    /** Writes every row and button state in both themes, one image per theme, at 100 % and 150 % scaling. */
    @Test
    void writesTheLookForReview() throws IOException {
        var dir = Path.of("target", "picker-render");
        Files.createDirectories(dir);
        for (var theme : List.of(Theme.LIGHT, Theme.DARK)) {
            for (var scale : new double[] { 1, 1.5 }) {
                var painter = new PickerPainter(theme, ACCENT, scale, GdiCanvas::isInstalled);
                var width = (int) Math.round(WIDTH * scale);
                var rowHeight = (int) Math.round(ROW_HEIGHT * scale);
                var parts = new ArrayList<ArgbImage>();
                for (var i = 0; i < ITEMS.size(); i++) {
                    var item = ITEMS.get(i);
                    var highlighted = i == 1;
                    var rowIcon = i % 2 == 0 ? icon() : null;
                    parts.add(render(width, rowHeight, canvas -> painter.paintRow(canvas, item, highlighted, rowIcon)));
                }
                var buttonWidth = (int) Math.round(96 * scale);
                var buttonHeight = (int) Math.round(32 * scale);
                for (var state : new boolean[][] { { false, false }, { false, true }, { true, false } }) {
                    parts.add(render(width, (int) Math.round(8 * scale), canvas -> canvas.fillRoundRect(0, 0, canvas.width(), canvas.height(), 0, 0xFF000000 | theme.background())));
                    var button = render(buttonWidth, buttonHeight, canvas -> painter.paintButton(canvas, "Cancel", state[0], state[1]));
                    parts.add(padTo(button, width, theme.background()));
                }
                var name = (theme.dark() ? "dark" : "light") + "-" + Math.round(scale * 100) + ".png";
                Files.write(dir.resolve(name), PngEncoder.encode(stack(parts)));
            }
        }
        assertTrue(Files.exists(dir.resolve("light-100.png")));
    }

    @Test
    void rowDrawsItsIcon() {
        var painter = painter(Theme.LIGHT);
        var row = render(WIDTH, ROW_HEIGHT, canvas -> painter.paintRow(canvas, ITEMS.get(2), false, icon()));
        // The icon column starts after the check column: 4 + 12 + 22 = 38, and the icon is 20 pixels.
        assertEquals(0x1E6FD9, pixel(row, 40, ROW_HEIGHT / 2));
    }

    /** A stand-in app icon: a blue rounded square with a white dot, at the size icons are sent in. */
    private static ArgbImage icon() {
        try (var canvas = new GdiCanvas(32, 32)) {
            canvas.fillRoundRect(0, 0, 32, 32, 12, 0xFF1E6FD9);
            canvas.fillEllipse(10, 10, 12, 12, 0xFFFFFFFF);
            return canvas.toImage();
        }
    }

    private static PickerPainter painter(Theme theme) {
        return new PickerPainter(theme, ACCENT, 1, GdiCanvas::isInstalled);
    }

    private static ArgbImage render(int width, int height, Consumer<GdiCanvas> drawing) {
        try (var canvas = new GdiCanvas(width, height)) {
            drawing.accept(canvas);
            return canvas.toImage();
        }
    }

    private static int pixel(ArgbImage image, int x, int y) {
        return image.argb()[y * image.width() + x] & 0xFFFFFF;
    }

    private static ArgbImage padTo(ArgbImage image, int width, int background) {
        var out = new int[width * image.height()];
        java.util.Arrays.fill(out, 0xFF000000 | background);
        for (var y = 0; y < image.height(); y++) {
            System.arraycopy(image.argb(), y * image.width(), out, y * width + (width - image.width()) / 2, image.width());
        }
        return new ArgbImage(width, image.height(), out);
    }

    private static ArgbImage stack(List<ArgbImage> parts) {
        var width = parts.getFirst().width();
        var height = parts.stream().mapToInt(ArgbImage::height).sum();
        var out = new int[width * height];
        var y = 0;
        for (var part : parts) {
            System.arraycopy(part.argb(), 0, out, y * width, part.argb().length);
            y += part.height();
        }
        return new ArgbImage(width, height, out);
    }
}
