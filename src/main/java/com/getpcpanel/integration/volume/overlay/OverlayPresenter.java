package com.getpcpanel.integration.volume.overlay;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.overlay.OverlaySurface.Mouse;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.SystemCanvas;
import com.getpcpanel.util.os.SystemTheme;
import com.sun.jna.Platform;

import lombok.extern.log4j.Log4j2;

/**
 * Shows an {@link OverlayContent} for a moment: draws it with the {@link OverlayRenderer} and gives it to the first
 * {@link OverlaySurface} of this system that takes it. All of that happens on a thread of its own, which only shows the
 * newest content, so {@link #show} never holds up the input thread it is called on. The thread sleeps while nothing shows.
 */
@Log4j2
class OverlayPresenter {
    /** How long the map stays after the mouse moved on it. */
    private static final long POINTING_NANOS = TimeUnit.SECONDS.toNanos(5);
    /** How long something stays pointed at once the mouse is beside it, so that going from one to the next doesn't flash. */
    private static final long LINGER_NANOS = TimeUnit.MILLISECONDS.toNanos(150);
    private static final long IDLE_NANOS = TimeUnit.MILLISECONDS.toNanos(16);

    private final List<OverlaySurface> surfaces;
    /** The time for content without one of its own, in place of the setting. */
    @Nullable private final Duration visible;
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

    /** The picture of {@link #showingMap}, which looks different while something on it is pointed at. */
    @Nullable private MapPicture mapPicture;
    /** Where the mouse was; null until it has been on the map. One that was there already means nothing by it. */
    @Nullable private Mouse mouse;
    private int pointedAt = -1;
    private long pointedSince;
    /** When the mouse last moved on the map, in {@link System#nanoTime()}; null when it didn't. */
    @Nullable private volatile Long movedAt;

    /**
     * @param size    of its usual size
     * @param visible for how long, from when it is on the screen; null for until it is hidden
     * @param until   when that is over, in {@link System#nanoTime()}; null while it isn't on the screen yet, or has no end
     */
    private record StandingMap(ControlMap controls, float size, @Nullable Duration visible, @Nullable Long until) {
        StandingMap started() {
            return visible == null || until != null ? this : new StandingMap(controls, size, visible, System.nanoTime() + visible.toNanos());
        }
    }

    private record MapPicture(OverlayPicture picture, float scale, int roomWidth, int roomHeight) {
    }

    /** Whether its time is up, which waits for someone who moves the mouse over it. */
    private boolean isOver(StandingMap shown) {
        return shown.until != null && isOver(System.nanoTime() - shown.until);
    }

    /** @param late how long its time has been up, in nanoseconds; negative before that */
    boolean isOver(long late) {
        var now = System.nanoTime();
        var moved = movedAt;
        return late >= 0 && (moved == null || now - moved >= POINTING_NANOS);
    }

    OverlayPresenter(List<OverlaySurface> surfaces) {
        this(surfaces, null);
    }

    OverlayPresenter(List<OverlaySurface> surfaces, @Nullable Duration visible) {
        this.surfaces = surfaces;
        this.visible = visible;
    }

    /** With the surfaces of this system. */
    static OverlayPresenter forThisSystem() {
        SystemTheme.prepare();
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

    /** Shows a device's controls, for {@code visible} or until {@link #hideMap}, this large compared to usual. */
    void showMap(ControlMap controls, float size, @Nullable Duration visible) {
        if (surfaces.isEmpty()) {
            return;
        }
        synchronized (this) {
            next.set(null);
            map = new StandingMap(controls, size, visible, null);
            movedAt = null;
            mapFirst = true;
        }
        LockSupport.unpark(thread());
    }

    /** Puts these controls in place of those that show, for as long as those would. */
    synchronized void updateMap(ControlMap controls) {
        var shown = map;
        if (shown != null) {
            map = new StandingMap(controls, shown.size, shown.visible, shown.until);
        }
    }

    synchronized void hideMap() {
        map = null;
    }

    boolean isMapShowing() {
        var shown = map;
        return shown != null && !isOver(shown);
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
                point();
                LockSupport.parkNanos(IDLE_NANOS);
            }
        }
    }

    /** Puts the map on the screen once nothing else shows, and takes it off when it is over. */
    private void showMap() {
        var due = map;
        if (due != null && isOver(due)) {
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
        if (showingMap == null) {
            mouse = null;
            pointedAt = -1;
        }
        mapPicture = null;
        present(due);
        if (showing == null) {
            log.info("No way to show the device's controls on this desktop");
            synchronized (this) {
                if (map == due) {
                    map = null;
                }
            }
        } else {
            var started = due.started();
            synchronized (this) {
                if (map == due) {
                    map = started;
                }
            }
            showingMap = started;
        }
    }

    private void present(StandingMap shown) {
        var save = styles;
        // in the middle, wherever the bar goes: it is large, and what the user looks at
        present(new OverlayFrame(new OverlayContent(-1, null, shown.controls.title(), null), new OverlayPlace(OverlayPosition.middleMiddle, 0), (scale, width, height) -> {
            var had = mapPicture;
            if (had == null || had.scale != scale || had.roomWidth != width || had.roomHeight != height) {
                had = new MapPicture(ControlMapRenderer.draw(shown.controls, save, shown.size, scale, width, height), scale, width, height);
                mapPicture = had;
            }
            return had.picture.pointedAt(pointedAt);
        }, true));
    }

    /** Follows the mouse over the map: what it is on stands out, and a click that reaches the map takes it away. */
    private void point() {
        var shown = showingMap;
        var drawn = mapPicture;
        if (shown == null || drawn == null || drawn.picture.areas().isEmpty()) {
            return;
        }
        Mouse at;
        try {
            at = showing.mouse();
        } catch (Throwable t) { // NOSONAR - as above
            failed(t);
            return;
        }
        if (at != null && at.clicked()) {
            hideMap();
            return;
        }
        var now = System.nanoTime();
        var moved = at != null && mouse != null && (at.x() != mouse.x() || at.y() != mouse.y());
        if (at != null) {
            mouse = at;
        }
        if (moved) {
            movedAt = now;
        }
        var item = at == null || movedAt == null ? -1 : drawn.picture.itemAt(at.x(), at.y());
        if (item >= 0 || pointedAt < 0) {
            pointedSince = now;
        }
        if (item != pointedAt && (item >= 0 || now - pointedSince >= LINGER_NANOS)) {
            pointedAt = item;
            present(shown);
            showingMap = showing == null ? null : shown;
        }
    }

    private void present(OverlayContent content) {
        var save = styles;
        present(new OverlayFrame(content, new OverlayPlace(save.getOverlayPosition(), save.getOverlayPadding()), (scale, width, height) -> draw(content, save, scale), false));
    }

    private void present(OverlayFrame frame) {
        var save = styles;
        try {
            showingMap = null;
            var taker = surfaces(save).filter(surface -> takes(surface, frame)).findFirst().orElse(null);
            if (taker != showing) {
                hide();
                showing = taker;
            }
            hideAt = System.nanoTime() + visibleFor(frame.content(), save).toNanos();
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

    private OverlayPicture draw(OverlayContent content, Save save, float scale) {
        var height = renderer.setStyles(save);
        renderer.setContent(content);
        var canvas = SystemCanvas.create(renderer.width(), height, scale);
        try {
            renderer.render(canvas);
            return OverlayPicture.of(canvas, 0, List.of());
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
            mapPicture = null;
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
