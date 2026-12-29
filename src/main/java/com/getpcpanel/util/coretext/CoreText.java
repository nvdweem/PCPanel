package com.getpcpanel.util.coretext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.getpcpanel.util.image.TextShaper;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

/**
 * Text drawn by macOS' own CoreText: any installed font, any script, and another font for the characters the chosen one
 * lacks. No call here takes or returns a rectangle, which Intel and Apple Silicon hand over differently.
 */
public final class CoreText implements TextShaper {
    private static final int UI_FONT_SYSTEM = 2;
    private static final int TRAIT_BOLD = 1 << 1;
    private static final int ALPHA_ONLY = 7;
    private static final int UTF_8 = 0x08000100;

    /** Held until the app ends, so JNA does not unload them between two uses; looked up at the first one. */
    @Nullable private static volatile Libraries libraries;

    private final Libraries lib = libraries();
    @Nullable private Pointer font;
    private int size;
    private int ascent;
    private int descent;

    private record Libraries(NativeLibrary objc, NativeLibrary coreFoundation, NativeLibrary coreGraphics, NativeLibrary coreText) {
    }

    private static Libraries libraries() {
        var held = libraries;
        if (held == null) {
            held = new Libraries(NativeLibrary.getInstance("objc"), NativeLibrary.getInstance("CoreFoundation"),
                    NativeLibrary.getInstance("CoreGraphics"), NativeLibrary.getInstance("CoreText"));
            libraries = held;
        }
        return held;
    }

    @Override
    public void setFont(String family, boolean bold, int size) {
        pooled(lib, () -> {
            release(font);
            font = font(family, size);
            if (bold) {
                var bolder = pointer(lib.coreText, "CTFontCreateCopyWithSymbolicTraits", font, 0.0, null, TRAIT_BOLD, TRAIT_BOLD);
                if (bolder != null) { // null for a family without a bold font
                    release(font);
                    font = bolder;
                }
            }
            this.size = size;
            ascent = (int) Math.round(number(lib.coreText, "CTFontGetAscent", font));
            descent = (int) Math.round(number(lib.coreText, "CTFontGetDescent", font));
            return null;
        });
    }

    private Pointer font(String family, int size) {
        if (!family.isBlank()) {
            var name = string(lib, family);
            var named = pointer(lib.coreText, "CTFontCreateWithName", name, (double) size, null);
            release(name);
            var found = pointer(lib.coreText, "CTFontCopyFamilyName", named);
            var installed = family.equalsIgnoreCase(text(lib, found)); // it gives Helvetica for a name it doesn't know
            release(found);
            if (installed) {
                return named;
            }
            release(named);
        }
        return pointer(lib.coreText, "CTFontCreateUIFontForLanguage", UI_FONT_SYSTEM, (double) size, null);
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
        return pooled(lib, () -> {
            var line = line(text);
            try {
                return width(line);
            } finally {
                release(line);
            }
        });
    }

    private int width(Pointer line) {
        return (int) Math.ceil(number(lib.coreText, "CTLineGetTypographicBounds", line, null, null, null));
    }

    @Override
    public Line draw(String text) {
        return pooled(lib, () -> {
            var line = line(text);
            // Letters can reach past the room their text takes, and those from another font higher or lower than this one's.
            var margin = Math.max(2, size / 2);
            var width = width(line) + 2 * margin;
            var baseline = ascent + margin;
            var height = baseline + descent + margin;
            try (var pixels = new Memory((long) width * height)) {
                pixels.clear();
                var drawing = pointer(lib.coreGraphics, "CGBitmapContextCreate", pixels, (long) width, (long) height, 8L, (long) width, null, ALPHA_ONLY);
                if (drawing == null) {
                    throw new IllegalStateException("No room to draw " + width + "x" + height + " pixels of text");
                }
                call(lib.coreGraphics, "CGContextSetTextPosition", drawing, (double) margin, (double) (height - baseline)); // measured from the bottom
                call(lib.coreText, "CTLineDraw", line, drawing);
                call(lib.coreGraphics, "CGContextRelease", drawing);
                return new Line(width, height, margin, baseline, pixels.getByteArray(0, width * height));
            } finally {
                release(line);
            }
        });
    }

    private Pointer line(String text) {
        var string = string(lib, text);
        try (var key = new Memory(Long.BYTES); var value = new Memory(Long.BYTES)) {
            key.setPointer(0, lib.coreText.getGlobalVariableAddress("kCTFontAttributeName").getPointer(0));
            value.setPointer(0, font);
            var attributes = pointer(lib.coreFoundation, "CFDictionaryCreate", null, key, value, 1L,
                    lib.coreFoundation.getGlobalVariableAddress("kCFTypeDictionaryKeyCallBacks"),
                    lib.coreFoundation.getGlobalVariableAddress("kCFTypeDictionaryValueCallBacks"));
            var attributed = pointer(lib.coreFoundation, "CFAttributedStringCreate", null, string, attributes);
            var line = pointer(lib.coreText, "CTLineCreateWithAttributedString", attributed);
            release(attributed);
            release(attributes);
            return line;
        } finally {
            release(string);
        }
    }

    @Override
    public void close() {
        release(font);
        font = null;
    }

    /** The names of the installed font families. */
    public static List<String> fontFamilies() {
        var lib = libraries();
        return pooled(lib, () -> {
            var families = pointer(lib.coreText, "CTFontManagerCopyAvailableFontFamilyNames");
            var count = lib.coreFoundation.getFunction("CFArrayGetCount").invokeLong(new Object[] { families });
            var names = new ArrayList<String>();
            for (var i = 0L; i < count; i++) {
                var name = text(lib, pointer(lib.coreFoundation, "CFArrayGetValueAtIndex", families, i));
                if (!name.isEmpty() && !name.startsWith(".")) { // with a dot: macOS' own, not to be asked for by name
                    names.add(name);
                }
            }
            call(lib.coreFoundation, "CFRelease", families);
            return names;
        });
    }

    private static Pointer string(Libraries lib, String text) {
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        try (var memory = new Memory(bytes.length + 1L)) {
            memory.write(0, bytes, 0, bytes.length);
            return pointer(lib.coreFoundation, "CFStringCreateWithBytes", null, memory, (long) bytes.length, UTF_8, (byte) 0);
        }
    }

    private static String text(Libraries lib, @Nullable Pointer string) {
        if (string == null) {
            return "";
        }
        try (var memory = new Memory(1024)) {
            var read = (byte) lib.coreFoundation.getFunction("CFStringGetCString").invokeInt(new Object[] { string, memory, memory.size(), UTF_8 }) != 0;
            return read ? memory.getString(0, "UTF-8") : "";
        }
    }

    /** Lets go of what macOS hands out for the moment, which on a thread of ours would otherwise stay until the thread ends. */
    private static <T> T pooled(Libraries lib, Supplier<T> work) {
        var pool = pointer(lib.objc, "objc_autoreleasePoolPush");
        try {
            return work.get();
        } finally {
            call(lib.objc, "objc_autoreleasePoolPop", pool);
        }
    }

    private void release(@Nullable Pointer object) {
        if (object != null) {
            call(lib.coreFoundation, "CFRelease", object);
        }
    }

    private static @Nullable Pointer pointer(NativeLibrary library, String function, Object... args) {
        return library.getFunction(function).invokePointer(args);
    }

    private static double number(NativeLibrary library, String function, Object... args) {
        return library.getFunction(function).invokeDouble(args);
    }

    private static void call(NativeLibrary library, String function, Object... args) {
        library.getFunction(function).invokeVoid(args);
    }
}
