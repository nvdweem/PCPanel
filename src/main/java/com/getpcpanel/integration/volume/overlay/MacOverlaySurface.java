package com.getpcpanel.integration.volume.overlay;

import java.time.Duration;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.util.tray.mac.MacMainThread;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

/**
 * The overlay as an AppKit window on the primary screen, over full-screen apps too. It ignores the mouse and never becomes
 * the key window, so clicks and the focus stay with the app under it. The window lives on the process's first thread, so
 * there is one only while the menu bar icon runs its event loop there.
 *
 * <p>Sizes and places are in points; a Retina screen has two pixels to a point, which the picture is drawn for. A size or
 * a point goes to AppKit as two numbers, and no call takes or returns a rectangle: Intel and Apple Silicon hand those over differently.
 */
class MacOverlaySurface implements OverlaySurface {
    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    /** kCGOverlayWindowLevel: above the Dock, the menu bar and other floating windows. */
    private static final long WINDOW_LEVEL = 102;
    /** On all spaces, staying put when they change, not in the window cycle, over a full-screen app. */
    private static final long COLLECTION_BEHAVIOR = 1 | 1 << 4 | 1 << 6 | 1 << 8;
    private static final long STYLE_BORDERLESS = 0;
    private static final int UTF_8 = 0x08000100;
    private static final long ANIMATION_NONE = 2;
    /** kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little: {@code 0xAARRGGBB} ints. */
    private static final int BITMAP_INFO = 2 | 2 << 12;

    /** @param free the part that the menu bar and the Dock leave free, measured from the top */
    private record Screen(int height, Rect free, float scale) {
    }

    // The main thread only.
    @Nullable private Pointer window;
    @Nullable private Pointer layer;
    @Nullable private Screen screen;
    @Nullable private Rect shownAt;
    @Nullable private Mouse mouse;

    @Override
    public boolean available() {
        return MacMainThread.isAvailable();
    }

    @Override
    public boolean show(OverlayFrame frame) throws InterruptedException {
        var on = screen();
        if (on == null) {
            return false;
        }
        var picture = frame.picture(on.scale, on.free.width(), on.free.height());
        var at = frame.place().in(on.free, picture.width(), picture.height());
        var image = image(picture.pixels(), picture.pixelWidth(), picture.pixelHeight());
        try {
            return MacMainThread.run(() -> show(image, on, at), TIMEOUT);
        } finally {
            call("CoreGraphics", "CGImageRelease", image);
        }
    }

    /** Asked each time: a screen can come, go or change its resolution, and the Dock can move. */
    @Nullable
    private Screen screen() throws InterruptedException {
        return MacMainThread.run(() -> screen = readScreen(), TIMEOUT) ? screen : null;
    }

    private static Screen readScreen() {
        var display = Function.getFunction("CoreGraphics", "CGMainDisplayID").invokeInt(new Object[0]);
        var width = Function.getFunction("CoreGraphics", "CGDisplayPixelsWide").invokeLong(new Object[] { display }); // points, despite the name
        var height = Function.getFunction("CoreGraphics", "CGDisplayPixelsHigh").invokeLong(new Object[] { display });
        var primary = msg(msg(cls("NSScreen"), "screens"), "firstObject");
        if (primary == null) {
            return new Screen((int) height, new Rect(0, 0, (int) width, (int) height), 1);
        }
        var scale = objc("objc_msgSend").invokeDouble(new Object[] { primary, sel("backingScaleFactor") });
        return new Screen((int) height, freeOfBars(primary, (int) height), (float) scale);
    }

    private static Rect freeOfBars(Pointer screen, int screenHeight) {
        var at = doubles(screen, "visibleFrame", 4); // x, y from the bottom, width, height
        return new Rect((int) at[0], (int) (screenHeight - at[1] - at[3]), (int) at[2], (int) at[3]);
    }

    /** A property that is a point or a rectangle, as its {@code count} numbers: asked for by name, it comes in an object. */
    static double[] doubles(Pointer receiver, String property, int count) {
        var name = pointer("CoreFoundation", "CFStringCreateWithCString", null, property, UTF_8);
        try (var value = new Memory((long) count * Double.BYTES)) {
            msg(msg(receiver, "valueForKey:", name), "getValue:size:", value, value.size());
            return value.getDoubleArray(0, count);
        } finally {
            call("CoreFoundation", "CFRelease", name);
        }
    }

    private void show(Pointer image, Screen on, Rect at) {
        if (window == null) {
            createWindow();
        }
        msg(cls("CATransaction"), "begin");
        msg(cls("CATransaction"), "setDisableActions:", (byte) 1); // or a new picture fades in over the previous one
        msg(layer, "setContentsScale:", (double) on.scale);
        msg(layer, "setContents:", image);
        msg(window, "setContentSize:", (double) at.width(), (double) at.height());
        msg(window, "setFrameOrigin:", (double) at.x(), (double) (on.height - at.y() - at.height())); // measured from the bottom
        msg(cls("CATransaction"), "commit");
        msg(window, "orderFrontRegardless");
        shownAt = at;
    }

    @Override
    @Nullable
    public Mouse mouse() throws InterruptedException {
        return MacMainThread.run(() -> mouse = readMouse(), TIMEOUT) ? mouse : null;
    }

    /** A window tells where the mouse is, measured from its bottom left, also one that ignores it. */
    @Nullable
    private Mouse readMouse() {
        if (window == null || shownAt == null || screen == null) {
            return null;
        }
        var point = doubles(window, "mouseLocationOutsideOfEventStream", 2);
        var x = point[0];
        var y = shownAt.height() - point[1];
        return x >= 0 && y >= 0 && x < shownAt.width() && y < shownAt.height() ? new Mouse((int) (x * screen.scale), (int) (y * screen.scale), false) : null;
    }

    private void createWindow() {
        var created = msg(msg(cls("NSWindow"), "alloc"), "init");
        msg(created, "setStyleMask:", STYLE_BORDERLESS);
        window = dressed(created, true);
        layer = msg(msg(window, "contentView"), "layer");
    }

    /** A new window made into one that shows a picture above all others: the contents of its content view's layer. */
    static Pointer dressed(Pointer created, boolean ignoresMouse) {
        NativeLibrary.getInstance("QuartzCore"); // the native image links neither this nor AppKit, whose loop already runs
        var layer = msg(msg(cls("CALayer"), "alloc"), "init");
        var view = msg(msg(cls("NSView"), "alloc"), "init");
        msg(view, "setLayer:", layer);
        msg(view, "setWantsLayer:", (byte) 1);

        msg(created, "setReleasedWhenClosed:", (byte) 0);
        msg(created, "setOpaque:", (byte) 0);
        msg(created, "setBackgroundColor:", msg(cls("NSColor"), "clearColor"));
        msg(created, "setHasShadow:", (byte) 0);
        msg(created, "setIgnoresMouseEvents:", (byte) (ignoresMouse ? 1 : 0));
        msg(created, "setHidesOnDeactivate:", (byte) 0);
        msg(created, "setAnimationBehavior:", ANIMATION_NONE);
        msg(created, "setLevel:", WINDOW_LEVEL);
        msg(created, "setCollectionBehavior:", COLLECTION_BEHAVIOR);
        msg(created, "setContentView:", view);
        return created;
    }

    @Override
    public void hide() throws InterruptedException {
        MacMainThread.run(() -> {
            if (window != null) {
                msg(window, "orderOut:", (Pointer) null);
            }
        }, TIMEOUT);
    }

    /** A {@code CGImage} of premultiplied pixels; the caller releases it. */
    static Pointer image(int[] pixels, int width, int height) {
        var bytes = pixels.length * 4L;
        Pointer data;
        try (var memory = new Memory(bytes)) {
            memory.write(0, pixels, 0, pixels.length);
            data = pointer("CoreFoundation", "CFDataCreate", null, memory, bytes); // a copy
        }
        var provider = pointer("CoreGraphics", "CGDataProviderCreateWithCFData", data);
        var colors = pointer("CoreGraphics", "CGColorSpaceCreateWithName",
                NativeLibrary.getInstance("CoreGraphics").getGlobalVariableAddress("kCGColorSpaceSRGB").getPointer(0));
        try {
            var image = pointer("CoreGraphics", "CGImageCreate", (long) width, (long) height, 8L, 32L, width * 4L, colors, BITMAP_INFO, provider, null, (byte) 0, 0);
            if (image == null) {
                throw new IllegalStateException("No image of " + width + "x" + height);
            }
            return image;
        } finally {
            call("CoreGraphics", "CGColorSpaceRelease", colors);
            call("CoreGraphics", "CGDataProviderRelease", provider);
            call("CoreFoundation", "CFRelease", data);
        }
    }

    static Pointer cls(String name) {
        return objc("objc_getClass").invokePointer(new Object[] { name });
    }

    static Pointer sel(String name) {
        return objc("sel_registerName").invokePointer(new Object[] { name });
    }

    static Pointer msg(@Nullable Pointer receiver, String selector, Object... args) {
        var all = new Object[args.length + 2];
        all[0] = receiver;
        all[1] = sel(selector);
        System.arraycopy(args, 0, all, 2, args.length);
        return objc("objc_msgSend").invokePointer(all);
    }

    static Function objc(String name) {
        return Function.getFunction("objc", name);
    }

    private static Pointer pointer(String library, String function, Object... args) {
        return Function.getFunction(library, function).invokePointer(args);
    }

    static void call(String library, String function, Object... args) {
        Function.getFunction(library, function).invokeVoid(args);
    }
}
