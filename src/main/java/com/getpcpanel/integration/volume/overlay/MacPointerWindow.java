package com.getpcpanel.integration.volume.overlay;

import static com.getpcpanel.integration.volume.overlay.MacOverlaySurface.call;
import static com.getpcpanel.integration.volume.overlay.MacOverlaySurface.cls;
import static com.getpcpanel.integration.volume.overlay.MacOverlaySurface.msg;
import static com.getpcpanel.integration.volume.overlay.MacOverlaySurface.objc;
import static com.getpcpanel.integration.volume.overlay.MacOverlaySurface.sel;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.util.tray.mac.MacMainThread;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

/**
 * An AppKit panel that takes the mouse without making PCPanel the active app. As {@link MacOverlaySurface} it lives on the
 * process's first thread, whose event loop shows it what the mouse does before AppKit gets it.
 *
 * <p>macOS measures in points over all screens together. One scale, that of the sharpest screen, makes pixels of them, so that places
 * on screens with different ones never overlap.
 */
class MacPointerWindow implements PointerWindow {
    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    /** Borderless, and a click on it activates nothing. macOS only heeds that from the moment the panel is made. */
    private static final long STYLE_NONACTIVATING = 1 << 7;
    private static final long BACKING_BUFFERED = 2;

    private static final int LEFT_DOWN = 1;
    private static final int LEFT_UP = 2;
    private static final int RIGHT_UP = 4;
    private static final int MOVED = 5;
    private static final int LEFT_DRAGGED = 6;
    private static final int SCROLLED = 22;
    /** The left, right and any other button going down, as Quartz counts them. */
    private static final int[] PRESSES = { 1, 3, 25 };
    private static final int SESSION = 0; // kCGEventSourceStateCombinedSessionState
    private static final long CONTROL_KEY = 1 << 18;
    /** How far fingers go on a trackpad for one notch of a wheel, in points. */
    private static final double POINTS_PER_NOTCH = 10;

    /** @param free the part that the menu bar and the Dock leave free; both measured from the top, in points */
    private record Monitor(Rect all, Rect free) {
    }

    private final BlockingQueue<Input> events = new LinkedBlockingQueue<>();
    private final Predicate<Pointer> taker = this::takes;
    // Set on the main thread, read by the window's.
    private volatile List<Monitor> monitors = List.of();
    private volatile float scale = 1;
    // The window's thread only.
    private boolean noticesOutside;
    private boolean shown;
    private long presses;
    // The main thread only.
    @Nullable private Pointer window;
    @Nullable private Pointer layer;
    private int primaryHeight;
    private Rect at = new Rect(0, 0, 0, 0);
    private boolean down;
    private double wheel;

    @Override
    public boolean available() throws InterruptedException {
        return MacMainThread.isAvailable() && MacMainThread.run(this::readMonitors, TIMEOUT);
    }

    private void readMonitors() {
        var screens = msg(cls("NSScreen"), "screens");
        var count = Pointer.nativeValue(msg(screens, "count"));
        var found = new ArrayList<Monitor>();
        var sharpest = 1f;
        for (var i = 0L; i < count; i++) {
            var screen = msg(screens, "objectAtIndex:", i);
            var all = MacOverlaySurface.doubles(screen, "frame", 4);
            if (i == 0) {
                primaryHeight = (int) all[3];
            }
            found.add(new Monitor(fromTop(all), fromTop(MacOverlaySurface.doubles(screen, "visibleFrame", 4))));
            sharpest = Math.max(sharpest, (float) objc("objc_msgSend").invokeDouble(new Object[] { screen, sel("backingScaleFactor") }));
        }
        scale = sharpest;
        monitors = found;
    }

    private Rect fromTop(double[] frame) {
        return new Rect((int) frame[0], (int) (primaryHeight - frame[1] - frame[3]), (int) frame[2], (int) frame[3]);
    }

    private Rect pixels(Rect points) {
        return new Rect(Math.round(points.x() * scale), Math.round(points.y() * scale), Math.round(points.width() * scale), Math.round(points.height() * scale));
    }

    @Override
    public Optional<Screen> screenAt(Point place) {
        for (var monitor : monitors) {
            var all = pixels(monitor.all);
            if (place.x() >= all.x() && place.y() >= all.y() && place.x() < all.x() + all.width() && place.y() < all.y() + all.height()) {
                return Optional.of(new Screen(pixels(monitor.free), scale));
            }
        }
        return Optional.empty();
    }

    @Override
    public Screen primaryScreen() {
        if (monitors.isEmpty()) {
            throw new IllegalStateException("macOS tells of no screen");
        }
        return new Screen(pixels(monitors.getFirst().free), scale);
    }

    @Override
    @Nullable
    public Point mouse() throws InterruptedException {
        var found = new Point[1];
        return MacMainThread.run(() -> found[0] = readMouse(), TIMEOUT) ? found[0] : null;
    }

    private Point readMouse() {
        var mouse = MacOverlaySurface.doubles(cls("NSEvent"), "mouseLocation", 2);
        return point(mouse[0], mouse[1]);
    }

    /** From points measured from the bottom of the primary screen. */
    private Point point(double x, double y) {
        return new Point((int) Math.round(x * scale), (int) Math.round((primaryHeight - y) * scale));
    }

    @Override
    public void show(int[] pixels, Rect place, int top, int rows) throws InterruptedException {
        if (!shown) {
            shown = true;
            presses = presses(); // what was pressed before counts for nothing
        }
        var image = MacOverlaySurface.image(pixels, place.width(), place.height());
        try {
            onMainThread(() -> show(image, place));
        } finally {
            call("CoreGraphics", "CGImageRelease", image);
        }
    }

    @Override
    public void noticeClicksOutside() {
        noticesOutside = true;
    }

    /** How often a mouse button went down, on any window. */
    private static long presses() {
        var result = 0L;
        for (var kind : PRESSES) {
            result += Integer.toUnsignedLong(Function.getFunction("CoreGraphics", "CGEventSourceCounterForEventType").invokeInt(new Object[] { SESSION, kind }));
        }
        return result;
    }

    private void show(Pointer image, Rect place) {
        if (window == null) {
            createWindow();
        }
        var appears = at.width() == 0;
        var resized = place.width() != at.width() || place.height() != at.height();
        at = place;
        ShownPointerWindows.at(this, at);
        msg(cls("CATransaction"), "begin");
        msg(cls("CATransaction"), "setDisableActions:", (byte) 1); // or a new picture fades in over the previous one
        msg(layer, "setContentsScale:", (double) scale);
        msg(layer, "setContents:", image);
        if (resized) {
            msg(window, "setContentSize:", (double) place.width() / scale, (double) place.height() / scale);
            putInPlace();
        }
        msg(cls("CATransaction"), "commit");
        if (appears) {
            MacMainThread.takeEvents(taker);
            msg(window, "orderFrontRegardless");
        }
    }

    private void putInPlace() {
        msg(window, "setFrameOrigin:", (double) at.x() / scale, primaryHeight - (double) (at.y() + at.height()) / scale); // measured from the bottom
    }

    @Override
    public void move(int x, int y) throws InterruptedException {
        onMainThread(() -> {
            at = new Rect(x, y, at.width(), at.height());
            ShownPointerWindows.at(this, at);
            putInPlace();
        });
    }

    private void createWindow() {
        window = MacOverlaySurface.dressed(panel(), false);
        layer = msg(msg(window, "contentView"), "layer");
    }

    /** Made through an {@code NSInvocation}, which takes the rectangle from memory: Intel and Apple Silicon hand one over differently. */
    private static Pointer panel() {
        var type = cls("NSPanel");
        var init = sel("initWithContentRect:styleMask:backing:defer:");
        var invocation = msg(cls("NSInvocation"), "invocationWithMethodSignature:", msg(type, "instanceMethodSignatureForSelector:", init));
        msg(invocation, "setSelector:", init);
        try (var rect = new Memory(4 * Double.BYTES); var style = new Memory(Long.BYTES); var backing = new Memory(Long.BYTES); var defer = new Memory(1)) {
            rect.write(0, new double[] { 0, 0, 1, 1 }, 0, 4);
            style.setLong(0, STYLE_NONACTIVATING);
            backing.setLong(0, BACKING_BUFFERED);
            defer.setByte(0, (byte) 0);
            msg(invocation, "setArgument:atIndex:", rect, 2L); // after the receiver and the selector
            msg(invocation, "setArgument:atIndex:", style, 3L);
            msg(invocation, "setArgument:atIndex:", backing, 4L);
            msg(invocation, "setArgument:atIndex:", defer, 5L);
            msg(invocation, "invokeWithTarget:", msg(type, "alloc"));
            var made = new PointerByReference();
            msg(invocation, "getReturnValue:", made);
            if (made.getValue() == null) {
                throw new IllegalStateException("macOS makes no panel");
            }
            return made.getValue();
        }
    }

    /** On the main thread, for every event of the app. */
    private boolean takes(Pointer event) {
        if (window == null || !window.equals(msg(event, "window"))) {
            return false;
        }
        var type = (int) Pointer.nativeValue(msg(event, "type"));
        switch (type) {
            case LEFT_DOWN -> {
                if ((Pointer.nativeValue(msg(event, "modifierFlags")) & CONTROL_KEY) != 0) { // the right button of a mouse with one
                    add(Kind.menu, onWindow(event), 0);
                } else {
                    down = true;
                    add(Kind.down, onWindow(event), 0);
                }
            }
            case LEFT_UP -> {
                if (down) {
                    down = false;
                    add(Kind.up, readMouse(), 0);
                }
            }
            case RIGHT_UP -> add(Kind.menu, onWindow(event), 0);
            case MOVED, LEFT_DRAGGED -> add(Kind.move, readMouse(), 0); // not from the event: the window moves along when it is dragged
            case SCROLLED -> scrolled(event);
            default -> {
                return false;
            }
        }
        return true;
    }

    private Point onWindow(Pointer event) {
        var place = MacOverlaySurface.doubles(event, "locationInWindow", 2); // from its bottom left
        return new Point(at.x() + (int) Math.round(place[0] * scale), at.y() + at.height() - (int) Math.round(place[1] * scale));
    }

    /** Away from you is up, also with "natural" scrolling, which turns it around for pages. */
    private void scrolled(Pointer event) {
        if (msg(event, "momentumPhase") != null) {
            return; // the fingers are off it
        }
        var far = objc("objc_msgSend").invokeDouble(new Object[] { event, sel("scrollingDeltaY") });
        if (isTrue(event, "isDirectionInvertedFromDevice")) {
            far = -far;
        }
        // A wheel's own steps go faster the faster it turns, and may be a tenth of a line.
        wheel = isTrue(event, "hasPreciseScrollingDeltas") ? wheel + far / POINTS_PER_NOTCH : Math.signum(far);
        var notches = (int) wheel;
        wheel -= notches;
        if (notches != 0) {
            add(Kind.scroll, onWindow(event), notches);
        }
    }

    private static boolean isTrue(Pointer receiver, String selector) {
        return (objc("objc_msgSend").invokeInt(new Object[] { receiver, sel(selector) }) & 0xFF) != 0;
    }

    private void add(Kind kind, Point place, int notches) {
        events.add(new Input(kind, place.x(), place.y(), notches));
    }

    @Override
    public List<Input> inputs(int millis) throws InterruptedException {
        var inputs = new ArrayList<Input>();
        var first = events.poll(millis, TimeUnit.MILLISECONDS);
        if (first != null) {
            inputs.add(first);
            events.drainTo(inputs);
        }
        var now = noticesOutside ? presses() : presses;
        if (now != presses) {
            presses = now;
            var mouse = mouse();
            if (mouse != null && !ShownPointerWindows.isAt(mouse.x(), mouse.y())) {
                inputs.add(new Input(Kind.outside, mouse.x(), mouse.y()));
            }
        }
        return inputs;
    }

    @Override
    public void hide() throws InterruptedException {
        ShownPointerWindows.gone(this);
        shown = false;
        MacMainThread.run(() -> {
            MacMainThread.stopTakingEvents(taker);
            down = false;
            at = new Rect(0, 0, 0, 0);
            if (window != null) {
                msg(window, "orderOut:", (Pointer) null);
                msg(layer, "setContents:", (Pointer) null);
            }
        }, TIMEOUT);
        events.clear();
    }

    private static void onMainThread(Runnable action) throws InterruptedException {
        if (!MacMainThread.run(action, TIMEOUT)) {
            throw new IllegalStateException("The main thread is busy");
        }
    }
}
