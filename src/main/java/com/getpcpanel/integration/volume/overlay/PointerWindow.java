package com.getpcpanel.integration.volume.overlay;

import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.sun.jna.Platform;

/**
 * A window above all others that shows a picture and is used with the mouse, without ever taking the focus from the program
 * someone works in. One implementation per system; one thread uses it. All places and sizes are in pixels, measured over
 * all screens together.
 */
interface PointerWindow {
    enum Kind {
        /** The left button went down on the window; from then on the window hears of the mouse wherever it is, until {@link #up}. */
        down,
        up, move,
        /** The wheel turned over the window. */
        scroll,
        /** The right button was clicked on the window. */
        menu,
        /** The button that was down belongs to something else now, so no {@link #up} comes. */
        lost,
        /** A mouse button went down where no window like this of PCPanel is; only after {@link #noticeClicksOutside}. */
        outside
    }

    /** What the mouse did, and where. {@code notches} is how far the wheel turned, up positive. */
    record Input(Kind kind, int x, int y, int notches) {
        Input(Kind kind, int x, int y) {
            this(kind, x, y, 0);
        }
    }

    record Point(int x, int y) {
    }

    /**
     * @param free  the part that taskbars, menu bars and docks leave free
     * @param scale how many pixels go to a unit
     */
    record Screen(Rect free, float scale) {
    }

    /** The one for the system the app runs on. */
    static PointerWindow ofThisSystem() {
        if (Platform.isWindows()) {
            return new Win32PointerWindow();
        }
        return Platform.isMac() ? new MacPointerWindow() : new X11PointerWindow();
    }

    /** Whether this system has such windows now. */
    boolean available() throws Exception;

    /** The screen this place is on; empty when there is none. */
    Optional<Screen> screenAt(Point at) throws Exception;

    Screen primaryScreen() throws Exception;

    /** Where the mouse is; null when the system doesn't tell. */
    @Nullable
    Point mouse() throws Exception;

    /**
     * Shows a picture.
     *
     * @param pixels premultiplied {@code 0xAARRGGBB}, row by row; the window may go on using the array until the next call
     * @param top    the first row that changed since the last picture of the same size
     * @param rows   how many rows from there did
     */
    void show(int[] pixels, Rect at, int top, int rows) throws Exception;

    /** From the next time it shows on, {@link #inputs} tells of clicks outside it too. */
    void noticeClicksOutside();

    /** Puts the window elsewhere, with what it shows. */
    void move(int x, int y) throws Exception;

    /** Waits until the mouse does something, no longer than {@code millis}, and gives all it did. */
    List<Input> inputs(int millis) throws Exception;

    void hide() throws Exception;
}
