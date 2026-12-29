package com.getpcpanel.util.gdiplus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.Canvas;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.ptr.ShortByReference;

/**
 * A drawing surface of {@code width * height} pixels, drawn on with GDI+ ({@link GdiPlus}): anti-aliased shapes,
 * gradients, scaled images and text in any installed font. Windows only.
 *
 * <p>Coordinates are in pixels with the origin at the top left, and a shape covers the area between its edges: a
 * rectangle at {@code x} of width {@code w} fills the pixels {@code x .. x+w-1}. Colors are {@code 0xAARRGGBB} with
 * straight alpha. The pixels themselves are kept premultiplied, which is what a layered window takes
 * ({@link #copyPremultipliedTo}); {@link #toImage} converts them back.
 *
 * <p>A canvas belongs to the thread that uses it and is closed after use; it holds native memory and GDI+ objects.
 */
public final class GdiCanvas implements Canvas {
    private static final int LF_FACESIZE = 32;
    private static boolean started;

    private final int width;
    private final int height;
    private final Memory pixels;
    private final Pointer bitmap;
    private final Pointer graphics;
    private final Pointer textFormat;
    /** The fonts set so far, kept until the canvas closes: creating a GDI+ font is far slower than drawing with it. */
    private final Map<String, Font> fonts = new HashMap<>();
    private Pointer font;
    private int ascent;
    private int descent;

    private record Font(Pointer family, Pointer font, int ascent, int descent) {
    }

    public GdiCanvas(int width, int height) {
        startGdiPlus();
        this.width = width;
        this.height = height;
        pixels = new Memory((long) width * height * 4);
        pixels.clear();
        var ref = new PointerByReference();
        check(gdi().GdipCreateBitmapFromScan0(width, height, width * 4, GdiPlus.PIXEL_FORMAT_32BPP_PARGB, pixels, ref), "create the bitmap");
        bitmap = ref.getValue();
        check(gdi().GdipGetImageGraphicsContext(bitmap, ref), "create the graphics");
        graphics = ref.getValue();
        gdi().GdipSetSmoothingMode(graphics, GdiPlus.SMOOTHING_ANTIALIAS);
        gdi().GdipSetPixelOffsetMode(graphics, GdiPlus.PIXEL_OFFSET_HALF);
        gdi().GdipSetTextRenderingHint(graphics, GdiPlus.TEXT_ANTIALIAS_GRIDFIT);
        gdi().GdipSetInterpolationMode(graphics, GdiPlus.INTERPOLATION_HIGH_QUALITY_BICUBIC);
        textFormat = typographicFormat();
    }

    /** GDI+ is started once and stays up for the life of the process. */
    private static synchronized void startGdiPlus() {
        if (started) {
            return;
        }
        // GdiplusStartupInput: version 1, no debug callback, GDI+'s own background thread and codecs left on.
        try (var input = new Memory(24)) {
            input.clear();
            input.setInt(0, 1);
            check(gdi().GdiplusStartup(new PointerByReference(), input, null), "start GDI+");
        }
        started = true;
    }

    /**
     * The format text is measured and drawn with: no padding around the string, so a measured width is the width
     * drawn, and trailing spaces count.
     */
    private static Pointer typographicFormat() {
        var shared = new PointerByReference();
        check(gdi().GdipStringFormatGetGenericTypographic(shared), "get the text format");
        var own = new PointerByReference();
        check(gdi().GdipCloneStringFormat(shared.getValue(), own), "copy the text format");
        var flags = new IntByReference();
        gdi().GdipGetStringFormatFlags(own.getValue(), flags);
        gdi().GdipSetStringFormatFlags(own.getValue(), flags.getValue() | GdiPlus.STRING_FORMAT_MEASURE_TRAILING_SPACES);
        return own.getValue();
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    /** Whether the edges of shapes are smoothed, which they are unless this turns it off. */
    public void antialias(boolean on) {
        gdi().GdipSetSmoothingMode(graphics, on ? GdiPlus.SMOOTHING_ANTIALIAS : GdiPlus.SMOOTHING_NONE);
    }

    /** A rectangle whose corners are rounded by an ellipse {@code arc} wide and high, as {@code RoundRectangle2D}. */
    @Override
    public void fillRoundRect(float x, float y, float w, float h, float arc, int argb) {
        var brush = solid(argb);
        try {
            fillRoundRect(x, y, w, h, arc, brush);
        } finally {
            gdi().GdipDeleteBrush(brush);
        }
    }

    /** As {@link #fillRoundRect(float, float, float, float, float, int)}, filled with a color running from one point to another. */
    @Override
    public void fillRoundRect(float x, float y, float w, float h, float arc, float x1, float y1, int argb1, float x2, float y2, int argb2) {
        var ref = new PointerByReference();
        // Flipped tiling: a pixel that falls just past an end of the gradient takes that end's color, not the other's.
        if (gdi().GdipCreateLineBrush(new float[] { x1, y1 }, new float[] { x2, y2 }, argb1, argb2, GdiPlus.WRAP_TILE_FLIP_XY, ref) != 0) {
            return;
        }
        try {
            fillRoundRect(x, y, w, h, arc, ref.getValue());
        } finally {
            gdi().GdipDeleteBrush(ref.getValue());
        }
    }

    private void fillRoundRect(float x, float y, float w, float h, float arc, Pointer brush) {
        if (w <= 0 || h <= 0) {
            return;
        }
        var ref = new PointerByReference();
        check(gdi().GdipCreatePath(0, ref), "create a path");
        var path = ref.getValue();
        try {
            var d = Math.min(arc, Math.min(w, h));
            if (d <= 0) {
                gdi().GdipAddPathRectangle(path, x, y, w, h);
            } else {
                gdi().GdipAddPathArc(path, x, y, d, d, 180, 90);
                gdi().GdipAddPathArc(path, x + w - d, y, d, d, 270, 90);
                gdi().GdipAddPathArc(path, x + w - d, y + h - d, d, d, 0, 90);
                gdi().GdipAddPathArc(path, x, y + h - d, d, d, 90, 90);
                gdi().GdipClosePathFigure(path);
            }
            gdi().GdipFillPath(graphics, brush, path);
        } finally {
            gdi().GdipDeletePath(path);
        }
    }

    public void fillEllipse(float x, float y, float w, float h, int argb) {
        if (w <= 0 || h <= 0) {
            return;
        }
        var ref = new PointerByReference();
        check(gdi().GdipCreatePath(0, ref), "create a path");
        var path = ref.getValue();
        var brush = solid(argb);
        try {
            gdi().GdipAddPathEllipse(path, x, y, w, h);
            gdi().GdipFillPath(graphics, brush, path);
        } finally {
            gdi().GdipDeleteBrush(brush);
            gdi().GdipDeletePath(path);
        }
    }

    @Override
    public void fillCircle(float x, float y, float size, int argb) {
        fillEllipse(x, y, size, size, argb);
    }

    /** Limits what is drawn next to a rectangle, until {@link #resetClip}. */
    @Override
    public void clip(float x, float y, float w, float h) {
        gdi().GdipSetClipRect(graphics, x, y, w, h, GdiPlus.COMBINE_REPLACE);
    }

    @Override
    public void resetClip() {
        gdi().GdipResetClip(graphics);
    }

    /** Draws an image scaled to the given rectangle. */
    @Override
    public void drawImage(ArgbImage image, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        var source = image.argb();
        try (var data = new Memory((long) source.length * 4)) {
            data.write(0, source, 0, source.length);
            var ref = new PointerByReference();
            if (gdi().GdipCreateBitmapFromScan0(image.width(), image.height(), image.width() * 4, GdiPlus.PIXEL_FORMAT_32BPP_ARGB, data, ref) != 0) {
                return;
            }
            var src = ref.getValue();
            Pointer attributes = null;
            try {
                // Flipped tiling keeps the scaler from blending the image's edge pixels with transparent ones outside it.
                if (gdi().GdipCreateImageAttributes(ref) == 0) {
                    attributes = ref.getValue();
                    gdi().GdipSetImageAttributesWrapMode(attributes, GdiPlus.WRAP_TILE_FLIP_XY, 0, false);
                }
                gdi().GdipDrawImageRectRectI(graphics, src, x, y, w, h, 0, 0, image.width(), image.height(), GdiPlus.UNIT_PIXEL, attributes, null, null);
            } finally {
                if (attributes != null) {
                    gdi().GdipDisposeImageAttributes(attributes);
                }
                gdi().GdipDisposeImage(src);
            }
        }
    }

    /**
     * The font for the text measured and drawn next, {@code size} pixels high. A family that is not installed, or
     * has no bold, falls back to the system's sans-serif and to its regular style. Each font is created once per
     * canvas.
     */
    @Override
    public void setFont(String family, boolean bold, int size) {
        var chosen = fonts.computeIfAbsent(family + '\u0000' + bold + '\u0000' + size, key -> createFont(family, bold, size));
        font = chosen.font();
        ascent = chosen.ascent();
        descent = chosen.descent();
    }

    private Font createFont(String family, boolean bold, int size) {
        var ref = new PointerByReference();
        if (gdi().GdipCreateFontFamilyFromName(new WString(family), null, ref) != 0) {
            check(gdi().GdipGetGenericFontFamilySansSerif(ref), "get a font");
        }
        var familyHandle = ref.getValue();
        var style = bold && styleAvailable(familyHandle, GdiPlus.FONT_STYLE_BOLD) ? GdiPlus.FONT_STYLE_BOLD : GdiPlus.FONT_STYLE_REGULAR;
        Pointer fontHandle = null;
        if (gdi().GdipCreateFont(familyHandle, size, style, GdiPlus.UNIT_PIXEL, ref) == 0) {
            fontHandle = ref.getValue();
        }
        var cellAscent = new ShortByReference();
        gdi().GdipGetCellAscent(familyHandle, style, cellAscent);
        var cellDescent = new ShortByReference();
        gdi().GdipGetCellDescent(familyHandle, style, cellDescent);
        var em = new ShortByReference();
        gdi().GdipGetEmHeight(familyHandle, style, em);
        return new Font(familyHandle, fontHandle, designUnitsToPixels(cellAscent, em, size), designUnitsToPixels(cellDescent, em, size));
    }

    private static boolean styleAvailable(Pointer family, int style) {
        var available = new IntByReference();
        return gdi().GdipIsStyleAvailable(family, style, available) == 0 && available.getValue() != 0;
    }

    /** How far the font reaches above the baseline, in pixels. */
    @Override
    public int ascent() {
        return ascent;
    }

    /** How far the font reaches below the baseline, in pixels. */
    @Override
    public int descent() {
        return descent;
    }

    private static int designUnitsToPixels(ShortByReference designUnits, ShortByReference em, float size) {
        var emHeight = em.getValue() & 0xFFFF;
        return emHeight == 0 ? 0 : Math.round(size * (designUnits.getValue() & 0xFFFF) / emHeight);
    }

    @Override
    public int stringWidth(String text) {
        if (font == null || text.isEmpty()) {
            return 0;
        }
        var bounds = new float[4];
        gdi().GdipMeasureString(graphics, new WString(text), text.length(), font, new float[4], textFormat, bounds, null, null);
        return (int) Math.ceil(bounds[2]);
    }

    /** Draws text starting at {@code x} with its baseline at {@code baseline}. */
    @Override
    public void drawString(String text, int x, int baseline, int argb) {
        if (font == null || text.isEmpty()) {
            return;
        }
        var brush = solid(argb);
        try {
            gdi().GdipDrawString(graphics, new WString(text), text.length(), font, new float[] { x, baseline - ascent(), 0, 0 }, textFormat, brush);
        } finally {
            gdi().GdipDeleteBrush(brush);
        }
    }

    private static Pointer solid(int argb) {
        var ref = new PointerByReference();
        check(gdi().GdipCreateSolidFill(argb, ref), "create a brush");
        return ref.getValue();
    }

    /** Copies the pixels, premultiplied, top row first, as the bytes B, G, R, A: the layout of a 32-bit top-down DIB. */
    public void copyPremultipliedTo(Pointer destination) {
        var data = premultiplied();
        destination.write(0, data, 0, data.length);
    }

    @Override
    public int[] premultiplied() {
        return pixels.getIntArray(0, width * height);
    }

    /** What was drawn, as an image with straight alpha. */
    @Override
    public ArgbImage toImage() {
        var data = pixels.getIntArray(0, width * height);
        for (var i = 0; i < data.length; i++) {
            var a = data[i] >>> 24;
            if (a != 0 && a != 0xFF) {
                var r = Math.min(255, ((data[i] >> 16 & 0xFF) * 255 + a / 2) / a);
                var g = Math.min(255, ((data[i] >> 8 & 0xFF) * 255 + a / 2) / a);
                var b = Math.min(255, ((data[i] & 0xFF) * 255 + a / 2) / a);
                data[i] = a << 24 | r << 16 | g << 8 | b;
            }
        }
        return new ArgbImage(width, height, data);
    }

    private void releaseFonts() {
        for (var created : fonts.values()) {
            if (created.font() != null) {
                gdi().GdipDeleteFont(created.font());
            }
            gdi().GdipDeleteFontFamily(created.family());
        }
        fonts.clear();
        font = null;
    }

    @Override
    public void close() {
        releaseFonts();
        gdi().GdipDeleteStringFormat(textFormat);
        gdi().GdipDeleteGraphics(graphics);
        gdi().GdipDisposeImage(bitmap);
        pixels.close();
    }

    /** Whether the font family {@code family} is installed, so {@link #setFont} draws with it rather than a fallback. */
    public static boolean isInstalled(String family) {
        startGdiPlus();
        var ref = new PointerByReference();
        if (gdi().GdipCreateFontFamilyFromName(new WString(family), null, ref) != 0) {
            return false;
        }
        gdi().GdipDeleteFontFamily(ref.getValue());
        return true;
    }

    /** The names of the installed font families, which are the ones {@link #setFont} can draw with. */
    public static List<String> fontFamilies() {
        startGdiPlus();
        var collection = new PointerByReference();
        check(gdi().GdipNewInstalledFontCollection(collection), "list the fonts");
        var count = new IntByReference();
        check(gdi().GdipGetFontCollectionFamilyCount(collection.getValue(), count), "count the fonts");
        var families = new Pointer[count.getValue()];
        var found = new IntByReference();
        if (families.length == 0 || gdi().GdipGetFontCollectionFamilyList(collection.getValue(), families.length, families, found) != 0) {
            return List.of();
        }
        var names = new ArrayList<String>(found.getValue());
        var name = new char[LF_FACESIZE];
        for (var i = 0; i < found.getValue(); i++) {
            if (gdi().GdipGetFamilyName(families[i], name, (short) 0) == 0) {
                names.add(Native.toString(name));
            }
        }
        return names;
    }

    /** Read on each use, not kept in a constant: this class is initialized while the native image is built, the library when it runs. */
    private static GdiPlus gdi() {
        return GdiPlus.INSTANCE;
    }

    private static void check(int status, String what) {
        if (status != 0) {
            throw new IllegalStateException("GDI+ could not " + what + " (status " + status + ")");
        }
    }
}
