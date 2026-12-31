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
    private static final long IDLE_NANOS = TimeUnit.MILLISECONDS.toNanos(16);

    private final List<OverlaySurface> surfaces;
    /** The time for content without one of its own, in place of the setting. */
    @Nullable private final Duration visible;
    private final AtomicReference<OverlayContent> next = new AtomicReference<>();
    private volatile Save styles = new Save();
    @Nullable private Thread thread;

    // The presenter's thread only.
    private final OverlayRenderer renderer = new OverlayRenderer();
    @Nullable private OverlaySurface showing;
    private long hideAt;
    private boolean failed;

    OverlayPresenter(List<OverlaySurface> surfaces) {
        this(surfaces, null);
    }

    OverlayPresenter(List<OverlaySurface> surfaces, @Nullable Duration visible) {
        this.surfaces = surfaces;
        this.visible = visible;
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
            if (showing == null) {
                if (next.get() == null) {
                    LockSupport.park();
                }
            } else if (System.nanoTime() - hideAt >= 0) {
                hide();
            } else {
                idle();
                LockSupport.parkNanos(IDLE_NANOS);
            }
        }
    }

    private void present(OverlayContent content) {
        var save = styles;
        try (var frame = new OverlayFrame(content, new OverlayPlace(save.getOverlayPosition(), save.getOverlayPadding()), scale -> draw(content, save, scale))) {
            var taker = surfaces(save).filter(surface -> takes(surface, frame)).findFirst().orElse(null);
            if (taker != showing) {
                hide();
                showing = taker;
            }
            hideAt = System.nanoTime() + visibleFor(content, save).toNanos();
        } catch (Throwable t) { // NOSONAR - a frame that fails is skipped; the overlay must never end the app or this thread
            failed(t);
        }
    }

    /** The content's own time, else the one in the settings. */
    Duration visibleFor(OverlayContent content, Save save) {
        if (content.seconds() != null) {
            return Duration.ofSeconds(content.seconds());
        }
        return visible != null ? visible : Duration.ofSeconds(save.getOverlaySeconds());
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
