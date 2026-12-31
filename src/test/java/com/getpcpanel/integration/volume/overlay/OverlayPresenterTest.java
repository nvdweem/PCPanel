package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.OverlaySurface.Mouse;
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
        /** Where the mouse is; then it asks for the picture too. */
        volatile Mouse mouse;
        volatile OverlayPicture picture;
        private final Semaphore asked = new Semaphore(0);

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
                if (mouse != null) {
                    picture = frame.picture(1, 1920, 1040);
                }
                events.add(name + " shows " + frame.content().name());
            }
            return shows;
        }

        @Override
        public Mouse mouse() {
            var at = mouse;
            asked.release();
            return at;
        }

        /** Moves the mouse once the presenter knows where it was. */
        void moveTo(Mouse to) throws InterruptedException {
            asked.drainPermits();
            assertTrue(asked.tryAcquire(1, TimeUnit.MINUTES));
            mouse = to;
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
    void staysAsLongAsTheContentSays() throws InterruptedException {
        events.clear();
        new OverlayPresenter(List.of(new Surface("only")), Duration.ofDays(1)).show(new OverlayContent(0.5f, 0.5f, null, "a", null, -1, 0));
        assertEquals("only shows a", nextEvent());
        assertEquals("only hides", nextEvent());
    }

    @Test
    void theTimeInTheSettingsIsForContentWithoutOneOfItsOwn() {
        var presenter = new OverlayPresenter(List.of());
        var save = new Save();
        assertEquals(Duration.ofSeconds(2), presenter.visibleFor(content("a"), save));
        save.setOverlaySeconds(5);
        assertEquals(Duration.ofSeconds(5), presenter.visibleFor(content("a"), save));
        assertEquals(Duration.ofSeconds(1), presenter.visibleFor(new OverlayContent(0.5f, 0.5f, null, "a", null, -1, 1), save));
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
        presenter.showMap(MAP, 1, null);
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
        new OverlayPresenter(List.of(new Surface("only")), Duration.ofDays(1)).showMap(MAP, 1, Duration.ofMillis(50));
        assertEquals("only shows map", nextEvent());
        assertEquals("only hides", nextEvent());
    }

    @Test
    void theMapShowsOverContentThatIsStillThere() throws InterruptedException {
        events.clear();
        var presenter = new OverlayPresenter(List.of(new Surface("only")), Duration.ofDays(1));
        presenter.show(content("a"));
        assertEquals("only shows a", nextEvent());
        presenter.showMap(MAP, 1, null);
        assertEquals("only shows map", nextEvent());
    }

    private static ControlMap twoKnobs() {
        var lines = List.of(new ControlMap.Line("", "Spotify"));
        var knob = new ControlMap.Control(ControlMap.Kind.KNOB, "K1", null, List.of(), 0, null, lines, null, null);
        var other = new ControlMap.Control(ControlMap.Kind.KNOB, "K2", null, List.of(), 0, null, lines, null, null);
        return new ControlMap("map", "", List.of(List.of(knob, other)), null, null, null, null);
    }

    private static Mouse on(OverlayPicture picture, int item, boolean clicked) {
        var area = picture.areas().stream().filter(a -> a.item() == item).findFirst().orElseThrow();
        return new Mouse((int) (area.x() + area.width() / 2), (int) (area.y() + area.height() / 2), clicked);
    }

    @Test
    void theMouseMakesAControlStandOutAndAClickTakesTheMapAway() throws InterruptedException {
        events.clear();
        var surface = new Surface("only");
        surface.mouse = new Mouse(0, 0, false);
        var presenter = new OverlayPresenter(List.of(surface), Duration.ofDays(1));
        presenter.showMap(twoKnobs(), 1, null);
        assertEquals("only shows map", nextEvent());
        var plain = surface.picture;

        surface.moveTo(on(plain, 1, false));
        assertEquals("only shows map", nextEvent());
        assertArrayEquals(plain.pointedAt(1).pixels(), surface.picture.pixels());

        surface.mouse = new Mouse(0, 0, false);
        assertEquals("only shows map", nextEvent());
        assertArrayEquals(plain.pixels(), surface.picture.pixels());
        assertTrue(presenter.isMapShowing());

        surface.mouse = on(plain, 0, true);
        assertEquals("only hides", nextEvent());
        assertFalse(presenter.isMapShowing());
    }

    @Test
    void aMouseThatWasThereAlreadyPointsAtNothing() throws InterruptedException {
        events.clear();
        var surface = new Surface("only");
        surface.mouse = on(ControlMapRenderer.draw(twoKnobs(), new Save(), 1, 1, 1920, 1040), 1, false);
        var presenter = new OverlayPresenter(List.of(surface), Duration.ofDays(1));
        presenter.showMap(twoKnobs(), 1, Duration.ofMillis(200));
        assertEquals("only shows map", nextEvent());
        assertEquals("only hides", nextEvent());
    }

    @Test
    void aMapStaysForWhoMovesTheMouseOverIt() throws InterruptedException {
        events.clear();
        var surface = new Surface("only");
        surface.mouse = new Mouse(0, 0, false);
        var presenter = new OverlayPresenter(List.of(surface), Duration.ofDays(1));
        presenter.showMap(twoKnobs(), 1, null);
        assertEquals("only shows map", nextEvent());
        surface.moveTo(on(surface.picture, 1, false));
        assertEquals("only shows map", nextEvent());
        assertFalse(presenter.isOver(0L));
    }
}
