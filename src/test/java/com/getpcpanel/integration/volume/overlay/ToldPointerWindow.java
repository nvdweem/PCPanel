package com.getpcpanel.integration.volume.overlay;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.sun.jna.Platform;

/** A real window, which tells in what the system measures the mouse in where it is, and how many pictures it is given. */
record ToldPointerWindow(PointerWindow window) implements PointerWindow {
    static final AtomicInteger frames = new AtomicInteger();
    static volatile float perUnit = 1;
    static volatile int width;
    static volatile int height;

    @Override
    public boolean available() throws Exception {
        return window.available();
    }

    @Override
    public Optional<Screen> screenAt(Point at) throws Exception {
        return window.screenAt(at);
    }

    @Override
    public Screen primaryScreen() throws Exception {
        return window.primaryScreen();
    }

    @Override
    public Point mouse() throws Exception {
        return window.mouse();
    }

    @Override
    public void show(int[] pixels, Rect at, int top, int rows) throws Exception {
        window.show(pixels, at, top, rows);
        width = at.width();
        height = at.height();
        if (frames.getAndIncrement() == 0) {
            var scale = window.primaryScreen().scale();
            perUnit = Platform.isMac() ? scale : 1; // the mouse goes by points there, by pixels elsewhere
            tell("scale " + scale / perUnit + " " + scale);
            tellPlace(at.x(), at.y());
        }
    }

    private static void tellPlace(int x, int y) {
        tell("at " + Math.round(x / perUnit) + " " + Math.round(y / perUnit));
    }

    @Override
    public void noticeClicksOutside() {
        window.noticeClicksOutside();
    }

    @Override
    public void move(int x, int y) throws Exception {
        window.move(x, y);
        tellPlace(x, y);
    }

    @Override
    public List<Input> inputs(int millis) throws Exception {
        return window.inputs(millis);
    }

    @Override
    public void hide() throws Exception {
        window.hide();
    }

    static synchronized void tell(String what) {
        System.out.println(what);
        System.out.flush();
    }
}
