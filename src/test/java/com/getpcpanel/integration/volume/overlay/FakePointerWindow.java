package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;

/** A window on no screen, that does what the test's mouse does. */
final class FakePointerWindow implements PointerWindow {
    /** Two screens: the primary one, and one to the left of it. */
    private static final Screen PRIMARY = new Screen(new Rect(0, 0, 1920, 1040), 1);
    private static final Screen LEFT = new Screen(new Rect(-1280, 0, 1280, 1000), 1);
    final BlockingQueue<String> told = new LinkedBlockingQueue<>();
    private final BlockingQueue<Input> mouseDoes = new LinkedBlockingQueue<>();
    volatile Point mouse = new Point(900, 500);
    volatile boolean available = true;
    volatile boolean fails;
    volatile boolean noticesOutside;
    volatile Rect at;

    void does(Input input) {
        mouseDoes.add(input);
    }

    @Override
    public boolean available() {
        return available;
    }

    @Override
    public Optional<Screen> screenAt(Point at) {
        return at.x() < 0 ? Optional.of(LEFT) : at.x() < 1920 ? Optional.of(PRIMARY) : Optional.empty();
    }

    @Override
    public Screen primaryScreen() {
        return PRIMARY;
    }

    @Override
    public Point mouse() {
        return mouse;
    }

    @Override
    public void show(int[] pixels, Rect at, int top, int rows) {
        if (fails) {
            throw new IllegalStateException("no window today");
        }
        assertEquals(pixels.length, at.width() * at.height());
        this.at = at;
        told.add("shown");
    }

    @Override
    public void noticeClicksOutside() {
        noticesOutside = true;
    }

    @Override
    public void move(int x, int y) {
        told.add("moved " + x + " " + y);
    }

    @Override
    public List<Input> inputs(int millis) throws InterruptedException {
        var input = mouseDoes.poll(millis, TimeUnit.MILLISECONDS);
        return input == null ? List.of() : List.of(input);
    }

    @Override
    public void hide() {
        told.add("hidden");
    }
}
