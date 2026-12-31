package com.getpcpanel.integration.volume.overlay;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.Canvas;
import com.getpcpanel.util.image.SystemCanvas;
import com.sun.jna.Platform;

import lombok.extern.log4j.Log4j2;

/**
 * Shows an {@link OverlayContent} for a moment: draws it with the {@link OverlayRenderer} and gives it to the first
 * {@link OverlaySurface} of this system that takes it. All of that happens on a thread of its own, which only shows the
 * newest content, so {@link #show} never holds up the input thread it is called on. The thread sleeps while nothing shows.
 */
@Log4j2
class OverlayPresenter {
    private static final Duration VISIBLE = Duration.ofSeconds(2);
    private static final long IDLE_NANOS = TimeUnit.MILLISECONDS.toNanos(16);

    private final List<OverlaySurface> surfaces;
    private final long visibleNanos;
    private final AtomicReference<OverlayContent> next = new AtomicReference<>();
    /** What shows until its time is up, with the content of a control over it for a moment; null for nothing. */
    @Nullable private volatile StandingMap map;
    /** Whether the map has to show at once, over content that is still there. */
    private volatile boolean mapFirst;
    private volatile Save styles = new Save();
    @Nullable private Thread thread;

    // The presenter's thread only.
    private final OverlayRenderer renderer = new OverlayRenderer();
    @Nullable private OverlaySurface showing;
    @Nullable private StandingMap showingMap;
    private long hideAt;
    private boolean failed;

    /** @param until in {@link System#nanoTime()}; null for until it is hidden */
    private record StandingMap(ControlMap controls, @Nullable Long until) {
        boolean isOver() {
            return until != null && System.nanoTime() - until >= 0;
        }
    }

    OverlayPresenter(List<OverlaySurface> surfaces) {
        this(surfaces, VISIBLE);
    }

    OverlayPresenter(List<OverlaySurface> surfaces, Duration visible) {
        this.surfaces = surfaces;
        visibleNanos = visible.toNanos();
    }

    /** With the surfaces of this system. */
    static OverlayPresenter forThisSystem() {
        if (Platform.isWindows()) {
            return new OverlayPresenter(List.of(new Win32OverlaySurface()));
        }
        if (Platform.isLinux()) {
            return new OverlayPresenter(List.of(new X11OverlaySurface(), new KdeOsdSurface()));
        }
        if (Platform.isMac()) {
            return new OverlayPresenter(List.of(new MacOverlaySurface()));
        }
        return new OverlayPresenter(List.of());
    }

    /** The settings for the overlay's look and place. */
    void setStyles(Save save) {
        styles = save;
    }

    /** Whether PCPanel can draw the overlay here, in the look and place of the settings. */
    boolean canDraw() {
        return surfaces.stream().anyMatch(surface -> !surface.drawnByDesktop() && surface.works());
    }

    /** Whether the desktop has a display of its own for the overlay. */
    boolean desktopCanDraw() {
        return surfaces.stream().anyMatch(surface -> surface.drawnByDesktop() && surface.works());
    }

    /** The preferred one first: those PCPanel draws on, unless the desktop's own display was chosen. */
    private Stream<OverlaySurface> surfaces(Save save) {
        return surfaces.stream().sorted(Comparator.comparing(surface -> surface.drawnByDesktop() != save.isOverlayDrawnByDesktop()));
    }

    void show(OverlayContent content) {
        if (surfaces.isEmpty()) {
            return;
        }
        next.set(content);
        LockSupport.unpark(thread());
    }

    /** Shows a device's controls, for {@code visible} or until {@link #hideMap}. */
    void showMap(ControlMap controls, @Nullable Duration visible) {
        if (surfaces.isEmpty()) {
            return;
        }
        synchronized (this) {
            next.set(null);
            map = new StandingMap(controls, visible == null ? null : System.nanoTime() + visible.toNanos());
            mapFirst = true;
        }
        LockSupport.unpark(thread());
    }

    /** Puts these controls in place of those that show, for as long as those would. */
    synchronized void updateMap(ControlMap controls) {
        var shown = map;
        if (shown != null) {
            map = new StandingMap(controls, shown.until);
        }
    }

    synchronized void hideMap() {
        map = null;
    }

    boolean isMapShowing() {
        var shown = map;
        return shown != null && !shown.isOver();
    }

    private synchronized Thread thread() {
        if (thread == null) {
            thread = new Thread(this::run, "PCPanel Overlay");
            thread.setDaemon(true);
            thread.start();
        }
        return thread;
    }

    private void run() {
        while (true) {
            var content = next.getAndSet(null);
            if (content != null) {
                present(content);
            }
            showMap();
            if (showing == null) {
                if (next.get() == null) {
                    LockSupport.park();
                }
            } else if (showingMap == null && System.nanoTime() - hideAt >= 0) {
                hide();
            } else {
                idle();
                LockSupport.parkNanos(IDLE_NANOS);
            }
        }
    }

    /** Puts the map on the screen once nothing else shows, and takes it off when it is over. */
    private void showMap() {
        var due = map;
        if (due != null && due.isOver()) {
            synchronized (this) {
                if (map == due) {
                    map = null;
                }
            }
            due = map;
        }
        if (due == null) {
            mapFirst = false;
            if (showingMap != null) {
                hide();
            }
            return;
        }
        var busy = showing != null && showingMap == null && System.nanoTime() - hideAt < 0;
        if (due == showingMap || busy && !mapFirst) {
            return;
        }
        mapFirst = false;
        var controls = due.controls;
        var save = styles;
        // in the middle, wherever the bar goes: it is large, and what the user looks at
        present(new OverlayFrame(new OverlayContent(-1, null, controls.title(), null), new OverlayPlace(OverlayPosition.middleMiddle, 0),
                (scale, width, height) -> ControlMapRenderer.draw(controls, save, scale, width, height), true));
        if (showing == null) {
            log.info("No way to show the device's controls on this desktop");
            synchronized (this) {
                if (map == due) {
                    map = null;
                }
            }
        } else {
            showingMap = due;
        }
    }

    private void present(OverlayContent content) {
        var save = styles;
        present(new OverlayFrame(content, new OverlayPlace(save.getOverlayPosition(), save.getOverlayPadding()), (scale, width, height) -> draw(content, save, scale), false));
    }

    private void present(OverlayFrame shown) {
        var save = styles;
        try (var frame = shown) {
            showingMap = null;
            var taker = surfaces(save).filter(surface -> takes(surface, frame)).findFirst().orElse(null);
            if (taker != showing) {
                hide();
                showing = taker;
            }
            hideAt = System.nanoTime() + visibleNanos;
        } catch (Throwable t) { // NOSONAR - a frame that fails is skipped; the overlay must never end the app or this thread
            failed(t);
        }
    }

    private boolean takes(OverlaySurface surface, OverlayFrame frame) {
        try {
            return surface.available() && surface.show(frame);
        } catch (Throwable t) { // NOSONAR - as above: the next surface gets it
            failed(t);
            return false;
        }
    }

    private Canvas draw(OverlayContent content, Save save, float scale) {
        var height = renderer.setStyles(save);
        renderer.setContent(content);
        var canvas = SystemCanvas.create(renderer.width(), height, scale);
        try {
            renderer.render(canvas);
            return canvas;
        } catch (RuntimeException | Error e) {
            canvas.close();
            throw e;
        }
    }

    private void idle() {
        try {
            showing.idle();
        } catch (Throwable t) { // NOSONAR - as above
            failed(t);
        }
    }

    private void hide() {
        if (showing != null) {
            try {
                showing.hide();
            } catch (Throwable t) { // NOSONAR - as above
                failed(t);
            }
            showing = null;
            showingMap = null;
        }
    }

    /** The first failure is worth a warning; the same one for every step of a dial is not. */
    private void failed(Throwable t) {
        if (failed) {
            log.debug("The overlay failed again", t);
        } else {
            failed = true;
            log.warn("The overlay could not show something; hardware control is unaffected", t);
        }
    }
}
