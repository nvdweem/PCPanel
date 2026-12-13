package com.getpcpanel.integration.volume.overlay;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.ptr.ShortByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

/**
 * JNA binding for the flat API of GDI+ ({@code gdiplus.dll}, part of Windows): the 2D drawing library the overlay is
 * drawn with, through {@link GdiCanvas}. Every function returns a GDI+ status, 0 for success. Points and rectangles
 * are passed as {@code float[]} ({@code x, y} and {@code x, y, width, height}) and objects as opaque pointers, so no
 * JNA structure is involved.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}) and registered for
 * reflection (see {@code JnaWin32ReflectionConfig}) plus proxy-config.json.
 */
public interface GdiPlus extends StdCallLibrary {
    GdiPlus INSTANCE = Native.load("gdiplus", GdiPlus.class, W32APIOptions.DEFAULT_OPTIONS);

    /** 32 bits per pixel, alpha premultiplied: what a layered window takes. */
    int PIXEL_FORMAT_32BPP_PARGB = 0x000E200B;
    /** 32 bits per pixel, straight alpha: what an {@code ArgbImage} holds. */
    int PIXEL_FORMAT_32BPP_ARGB = 0x0026200A;
    int SMOOTHING_NONE = 3;
    int SMOOTHING_ANTIALIAS = 4;
    int PIXEL_OFFSET_HALF = 4;
    int TEXT_ANTIALIAS_GRIDFIT = 3;
    int INTERPOLATION_HIGH_QUALITY_BICUBIC = 7;
    int WRAP_TILE_FLIP_XY = 3;
    int UNIT_PIXEL = 2;
    int FONT_STYLE_REGULAR = 0;
    int FONT_STYLE_BOLD = 1;
    int COMBINE_REPLACE = 0;
    int STRING_FORMAT_MEASURE_TRAILING_SPACES = 0x0800;

    int GdiplusStartup(PointerByReference token, Pointer input, Pointer output);

    int GdipCreateBitmapFromScan0(int width, int height, int stride, int format, Pointer scan0, PointerByReference bitmap);

    int GdipGetImageGraphicsContext(Pointer image, PointerByReference graphics);

    int GdipDeleteGraphics(Pointer graphics);

    int GdipDisposeImage(Pointer image);

    int GdipSetSmoothingMode(Pointer graphics, int mode);

    int GdipSetPixelOffsetMode(Pointer graphics, int mode);

    int GdipSetTextRenderingHint(Pointer graphics, int hint);

    int GdipSetInterpolationMode(Pointer graphics, int mode);

    int GdipCreateSolidFill(int argb, PointerByReference brush);

    int GdipCreateLineBrush(float[] point1, float[] point2, int argb1, int argb2, int wrapMode, PointerByReference brush);

    int GdipDeleteBrush(Pointer brush);

    int GdipCreatePath(int fillMode, PointerByReference path);

    int GdipAddPathArc(Pointer path, float x, float y, float width, float height, float startAngle, float sweepAngle);

    int GdipAddPathRectangle(Pointer path, float x, float y, float width, float height);

    int GdipAddPathEllipse(Pointer path, float x, float y, float width, float height);

    int GdipClosePathFigure(Pointer path);

    int GdipDeletePath(Pointer path);

    int GdipFillPath(Pointer graphics, Pointer brush, Pointer path);

    int GdipSetClipRect(Pointer graphics, float x, float y, float width, float height, int combineMode);

    int GdipResetClip(Pointer graphics);

    int GdipCreateImageAttributes(PointerByReference attributes);

    int GdipSetImageAttributesWrapMode(Pointer attributes, int wrapMode, int argb, boolean clamp);

    int GdipDisposeImageAttributes(Pointer attributes);

    int GdipDrawImageRectRectI(Pointer graphics, Pointer image, int dstX, int dstY, int dstWidth, int dstHeight,
            int srcX, int srcY, int srcWidth, int srcHeight, int srcUnit, Pointer attributes, Pointer callback, Pointer callbackData);

    int GdipCreateFontFamilyFromName(WString name, Pointer fontCollection, PointerByReference family);

    int GdipGetGenericFontFamilySansSerif(PointerByReference family);

    int GdipDeleteFontFamily(Pointer family);

    int GdipIsStyleAvailable(Pointer family, int style, IntByReference available);

    int GdipCreateFont(Pointer family, float emSize, int style, int unit, PointerByReference font);

    int GdipDeleteFont(Pointer font);

    int GdipGetEmHeight(Pointer family, int style, ShortByReference emHeight);

    int GdipGetCellAscent(Pointer family, int style, ShortByReference cellAscent);

    int GdipGetCellDescent(Pointer family, int style, ShortByReference cellDescent);

    int GdipStringFormatGetGenericTypographic(PointerByReference format);

    int GdipCloneStringFormat(Pointer format, PointerByReference clone);

    int GdipGetStringFormatFlags(Pointer format, IntByReference flags);

    int GdipSetStringFormatFlags(Pointer format, int flags);

    int GdipDeleteStringFormat(Pointer format);

    int GdipMeasureString(Pointer graphics, WString text, int length, Pointer font, float[] layoutRect, Pointer format,
            float[] boundingBox, IntByReference codepointsFitted, IntByReference linesFilled);

    int GdipDrawString(Pointer graphics, WString text, int length, Pointer font, float[] layoutRect, Pointer format, Pointer brush);

    int GdipNewInstalledFontCollection(PointerByReference fontCollection);

    int GdipGetFontCollectionFamilyCount(Pointer fontCollection, IntByReference count);

    int GdipGetFontCollectionFamilyList(Pointer fontCollection, int count, Pointer[] families, IntByReference found);

    int GdipGetFamilyName(Pointer family, char[] name, short language);
}
