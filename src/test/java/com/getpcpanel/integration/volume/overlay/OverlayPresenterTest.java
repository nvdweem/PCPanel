package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.platform.process.KwinPanels.Taken;
import com.getpcpanel.profile.Save;

import dev.niels.x11.X11Monitor;

/** The first surface that can show the overlay does, and one that stops showing it is hidden. */
class OverlayPresenterTest {
    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();

    private class Surface implements OverlaySurface {
        private final String name;
        volatile boolean available = true;
        volatile boolean takes = true;
        volatile boolean fails;

        Surface(String name) {
            this.name = name;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public boolean drawnByDesktop() {
            return "desktop".equals(name);
        }

        @Override
        public boolean show(OverlayFrame frame) {
            if (fails) {
                throw new IllegalStateException("on purpose");
            }
            var shows = takes; // once: the test changes it as soon as it has the event
            if (shows) {
                events.add(name + " shows " + frame.content().name());
            }
            return shows;
        }

        @Override
        public void hide() {
            events.add(name + " hides");
        }
    }

    private static OverlayContent content(String name) {
        return new OverlayContent(0.5f, null, name, null);
    }

    private String nextEvent() throws InterruptedException {
        return events.poll(1, TimeUnit.MINUTES);
    }

    @Test
    void theNextSurfaceTakesOverFromOneThatCannotShowItNow() throws InterruptedException {
        events.clear();
        var first = new Surface("first");
        var presenter = new OverlayPresenter(List.of(first, new Surface("second")), Duration.ofDays(1));
        presenter.show(content("a"));
        assertEquals("first shows a", nextEvent());

        first.takes = false;
        presenter.show(content("b"));
        assertEquals("second shows b", nextEvent());
        assertEquals("first hides", nextEvent());

        first.takes = true;
        first.fails = true;
        presenter.show(content("c"));
        assertEquals("second shows c", nextEvent());
    }

    @Test
    void hidesByItself() throws InterruptedException {
        events.clear();
        new OverlayPresenter(List.of(new Surface("only")), Duration.ZERO).show(content("a"));
        assertEquals("only shows a", nextEvent());
        assertEquals("only hides", nextEvent());
    }

    @Test
    void theDesktopsOwnDisplayIsOnlyPreferredWhenChosen() throws InterruptedException {
        events.clear();
        var own = new Surface("own");
        var presenter = new OverlayPresenter(List.of(new Surface("desktop"), own), Duration.ofDays(1));
        presenter.show(content("a"));
        assertEquals("own shows a", nextEvent());

        own.available = false;
        presenter.show(content("b"));
        assertEquals("desktop shows b", nextEvent());
        assertEquals("own hides", nextEvent());

        own.available = true;
        presenter.show(content("c"));
        assertEquals("own shows c", nextEvent());
        assertEquals("desktop hides", nextEvent());

        var save = new Save();
        save.setOverlayDrawnByDesktop(true);
        presenter.setStyles(save);
        presenter.show(content("d"));
        assertEquals("desktop shows d", nextEvent());
        assertEquals("own hides", nextEvent());
    }

    @Test
    void tellsWhoCanDraw() {
        var desktop = new Surface("desktop");
        var own = new Surface("own");
        var presenter = new OverlayPresenter(List.of(desktop, own));
        assertTrue(presenter.canDraw());
        assertTrue(presenter.desktopCanDraw());
        desktop.available = false;
        assertTrue(presenter.canDraw());
        assertFalse(presenter.desktopCanDraw());
        own.available = false;
        assertFalse(presenter.canDraw());
    }

    @Test
    void anX11WindowNeedsALocalServerAndAKWinThatLetsClicksThrough() {
        assertTrue(X11OverlaySurface.usable(":0", null, "wayland-0"));
        assertTrue(X11OverlaySurface.usable(":0", "6", "wayland-0"));
        assertTrue(X11OverlaySurface.usable(":0", "5", null));
        assertFalse(X11OverlaySurface.usable(":0", "5", "wayland-0"));
        assertFalse(X11OverlaySurface.usable(null, null, "wayland-0"));
    }

    @Test
    void theSpacePanelsTakeGrowsWithTheMonitorsScale() {
        var taken = new Taken(0.1, 0, 0.05, 0.0775);
        assertEquals(new Rect(228, 40, 1088, 738), X11OverlaySurface.without(taken, new X11Monitor("DP-1", 100, 40, 1280, 800, true)));
        assertEquals(new Rect(356, 40, 2176, 1476), X11OverlaySurface.without(taken, new X11Monitor("DP-1", 100, 40, 2560, 1600, true)));
    }

    private static final ControlMap MAP = new ControlMap("map", "", List.of(), null, null, null, null);

    @Test
    void theMapComesBackAfterTheContentOfAControl() throws InterruptedException {
        events.clear();
        var presenter = new OverlayPresenter(List.of(new Surface("only")), Duration.ZERO);
        presenter.showMap(MAP, null);
        assertEquals("only shows map", nextEvent());
        presenter.show(content("a"));
        assertEquals("only shows a", nextEvent());
        assertEquals("only shows map", nextEvent());
        assertTrue(presenter.isMapShowing());

        presenter.hideMap();
        assertEquals("only hides", nextEvent());
        assertFalse(presenter.isMapShowing());
    }

    @Test
    void theMapGoesOnceItsTimeIsUp() throws InterruptedException {
        events.clear();
        new OverlayPresenter(List.of(new Surface("only")), Duration.ofDays(1)).showMap(MAP, Duration.ofMillis(50));
        assertEquals("only shows map", nextEvent());
        assertEquals("only hides", nextEvent());
    }

    @Test
    void theMapShowsOverContentThatIsStillThere() throws InterruptedException {
        events.clear();
        var presenter = new OverlayPresenter(List.of(new Surface("only")), Duration.ofDays(1));
        presenter.show(content("a"));
        assertEquals("only shows a", nextEvent());
        presenter.showMap(MAP, null);
        assertEquals("only shows map", nextEvent());
    }
}
