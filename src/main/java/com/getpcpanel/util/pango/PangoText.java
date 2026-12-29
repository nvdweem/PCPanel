package com.getpcpanel.util.pango;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.util.image.TextShaper;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Text drawn by Pango and cairo, which every Linux desktop has: any installed font, any script, and another font for the
 * characters the chosen one lacks. The libraries are looked up per instance, as this class is initialized while the native
 * image is built.
 */
public final class PangoText implements TextShaper {
    private static final double SCALE = 1024; // PANGO_SCALE: Pango's units in a pixel
    private static final int WEIGHT_NORMAL = 400;
    private static final int WEIGHT_BOLD = 700;
    private static final int FORMAT_A8 = 2;

    /**
     * Held until the app ends: JNA unloads a library nobody holds, and GLib never forgets a type, so Pango would wait
     * forever for its types once loaded again. Looked up at the first use, as a native image starts its classes at build time.
     */
    @Nullable private static volatile Libraries libraries;

    private final NativeLibrary gobject;
    private final NativeLibrary pango;
    private final NativeLibrary pangoCairo;
    private final NativeLibrary cairo;
    private final Pointer context;
    private final Pointer layout;
    private int ascent;
    private int descent;

    /** @throws UnsatisfiedLinkError without Pango or cairo */
    public PangoText() {
        var held = libraries();
        gobject = held.gobject;
        pango = held.pango;
        pangoCairo = held.pangoCairo;
        cairo = held.cairo;
        context = pointer(pango, "pango_font_map_create_context", fontMap(pangoCairo));
        layout = pointer(pango, "pango_layout_new", context);
        call(pango, "pango_layout_set_single_paragraph_mode", layout, 1);
    }

    private record Libraries(NativeLibrary glib, NativeLibrary gobject, NativeLibrary pango, NativeLibrary pangoCairo, NativeLibrary cairo) {
    }

    private static Libraries libraries() {
        var held = libraries;
        if (held == null) {
            synchronized (PangoText.class) {
                held = libraries;
                if (held == null) {
                    held = new Libraries(NativeLibrary.getInstance("libglib-2.0.so.0"), NativeLibrary.getInstance("libgobject-2.0.so.0"),
                            NativeLibrary.getInstance("libpango-1.0.so.0"), NativeLibrary.getInstance("libpangocairo-1.0.so.0"), NativeLibrary.getInstance("libcairo.so.2"));
                    libraries = held;
                }
            }
        }
        return held;
    }

    /** The thread's own, which keeps the fonts it has loaded. */
    private static Pointer fontMap(NativeLibrary pangoCairo) {
        return pointer(pangoCairo, "pango_cairo_font_map_get_default");
    }

    @Override
    public void setFont(String family, boolean bold, int size) {
        var font = pointer(pango, "pango_font_description_new");
        call(pango, "pango_font_description_set_family", font, utf8(family));
        call(pango, "pango_font_description_set_weight", font, bold ? WEIGHT_BOLD : WEIGHT_NORMAL);
        call(pango, "pango_font_description_set_absolute_size", font, size * SCALE);
        call(pango, "pango_layout_set_font_description", layout, font);
        var metrics = pointer(pango, "pango_context_get_metrics", context, font, null);
        ascent = pixels(number(pango, "pango_font_metrics_get_ascent", metrics));
        descent = pixels(number(pango, "pango_font_metrics_get_descent", metrics));
        call(pango, "pango_font_metrics_unref", metrics);
        call(pango, "pango_font_description_free", font);
    }

    @Override
    public int ascent() {
        return ascent;
    }

    @Override
    public int descent() {
        return descent;
    }

    @Override
    public int width(String text) {
        setText(text);
        var width = new IntByReference();
        call(pango, "pango_layout_get_pixel_size", layout, width, null);
        return width.getValue();
    }

    @Override
    public Line draw(String text) {
        setText(text);
        int[] ink;
        int[] logical;
        try (var inkRect = new Memory(16); var logicalRect = new Memory(16)) {
            call(pango, "pango_layout_get_pixel_extents", layout, inkRect, logicalRect);
            ink = inkRect.getIntArray(0, 4); // x, y, width, height
            logical = logicalRect.getIntArray(0, 4);
        }
        // Letters can reach past the room their text takes, such as an italic f; the pixel around it is for smooth edges.
        var left = Math.max(0, -ink[0]) + 1;
        var top = Math.max(0, -ink[1]) + 1;
        var width = left + Math.max(logical[2], ink[0] + ink[2]) + 1;
        var height = top + Math.max(logical[3], ink[1] + ink[3]) + 1;
        var baseline = top + pixels(number(pango, "pango_layout_get_baseline", layout));

        var surface = pointer(cairo, "cairo_image_surface_create", FORMAT_A8, width, height);
        var drawing = pointer(cairo, "cairo_create", surface);
        try {
            call(cairo, "cairo_move_to", drawing, (double) left, (double) top);
            call(pangoCairo, "pango_cairo_show_layout", drawing, layout);
            call(cairo, "cairo_surface_flush", surface);
            var covered = new byte[width * height];
            var data = pointer(cairo, "cairo_image_surface_get_data", surface);
            if (data != null) {
                var stride = number(cairo, "cairo_image_surface_get_stride", surface);
                for (var y = 0; y < height; y++) {
                    data.read((long) y * stride, covered, y * width, width);
                }
            }
            return new Line(width, height, left, baseline, covered);
        } finally {
            call(cairo, "cairo_destroy", drawing);
            call(cairo, "cairo_surface_destroy", surface);
        }
    }

    private void setText(String text) {
        call(pango, "pango_layout_set_text", layout, utf8(text), -1);
    }

    @Override
    public void close() {
        call(gobject, "g_object_unref", layout);
        call(gobject, "g_object_unref", context);
    }

    /** The names of the installed font families. */
    public static List<String> fontFamilies() {
        var held = libraries();
        var pango = held.pango;
        var list = new PointerByReference();
        var count = new IntByReference();
        call(pango, "pango_font_map_list_families", fontMap(held.pangoCairo), list, count);
        if (list.getValue() == null) {
            return List.of();
        }
        var names = new ArrayList<String>(count.getValue());
        for (var family : list.getValue().getPointerArray(0, count.getValue())) {
            names.add(pointer(pango, "pango_font_family_get_name", family).getString(0, "UTF-8"));
        }
        call(held.glib, "g_free", list.getValue());
        return names;
    }

    private static int pixels(int units) {
        return (int) Math.round(units / SCALE);
    }

    private static byte[] utf8(String text) {
        return (text.replace('\0', ' ') + '\0').getBytes(StandardCharsets.UTF_8);
    }

    private static @Nullable Pointer pointer(NativeLibrary library, String function, Object... args) {
        return library.getFunction(function).invokePointer(args);
    }

    private static int number(NativeLibrary library, String function, Object... args) {
        return library.getFunction(function).invokeInt(args);
    }

    private static void call(NativeLibrary library, String function, Object... args) {
        library.getFunction(function).invokeVoid(args);
    }
}
