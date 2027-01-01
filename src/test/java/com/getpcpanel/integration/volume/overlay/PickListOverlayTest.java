package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Content;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Listener;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.PickList;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Row;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Input;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Kind;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

/** The list on a screen of our own. */
class PickListOverlayTest {
    private FakePointerWindow screen;
    private BlockingQueue<String> told;
    private PickListOverlay sut;

    @BeforeEach
    void setUp() {
        screen = new FakePointerWindow();
        told = new LinkedBlockingQueue<>();
        sut = new PickListOverlay();
        sut.save = mock(SaveService.class);
        when(sut.save.get()).thenReturn(new Save());
        sut.windows = () -> screen;
    }

    @AfterEach
    void tearDown() {
        sut.stop();
    }

    private PickList list(String name) {
        var rows = new ArrayList<Row>();
        for (var i = 0; i < 5; i++) {
            rows.add(new Row("App " + i, "", false));
        }
        return sut.open(new Content("Title", "Hint", rows, 1), new Listener() {
            @Override
            public void highlighted(int index) {
                told.add(name + " highlighted " + index);
            }

            @Override
            public void chosen(int index) {
                told.add(name + " chosen " + index);
            }

            @Override
            public void cancelled() {
                told.add(name + " cancelled");
            }

            @Override
            public void unavailable() {
                told.add(name + " unavailable");
            }
        });
    }

    private Rect open() throws InterruptedException {
        list("one");
        assertEquals("shown", next(screen.told));
        return screen.at;
    }

    private void mouse(Kind kind, int x, int y) {
        screen.does(new Input(kind, x, y));
    }

    private static int row(Rect at, int row) {
        return at.y() + PickListPicture.HEADER + row * PickListPicture.ROW + 10;
    }

    private static String next(BlockingQueue<String> queue) throws InterruptedException {
        var event = queue.poll(30, TimeUnit.SECONDS);
        assertNotNull(event, "nothing happened");
        return event;
    }

    @Test
    void aClickInTheMiddleOfTheScreenChooses() throws Exception {
        var at = open();
        assertEquals(960, at.x() + at.width() / 2, 1);
        assertEquals(520, at.y() + at.height() / 2, 1);
        mouse(Kind.down, at.x() + 100, row(at, 3));
        assertEquals("one highlighted 3", next(told));
        mouse(Kind.up, at.x() + 100, row(at, 3));
        assertEquals("one chosen 3", next(told));
        assertEquals("shown", next(screen.told));
        assertEquals("hidden", next(screen.told), "gone before it is told");
    }

    @Test
    void lettingGoElsewhereChoosesNothing() throws Exception {
        var at = open();
        mouse(Kind.down, at.x() + 100, row(at, 3));
        mouse(Kind.up, at.x() + 100, row(at, 2));
        mouse(Kind.down, at.x() + 100, row(at, 4));
        mouse(Kind.lost, 0, 0);
        mouse(Kind.up, at.x() + 100, row(at, 4));
        screen.does(new Input(Kind.scroll, at.x(), at.y(), 2));
        assertEquals("one highlighted 3", next(told));
        assertEquals("one highlighted 4", next(told));
        assertEquals("one highlighted 2", next(told), "the wheel goes two up");
        screen.does(new Input(Kind.scroll, at.x(), at.y(), -9));
        assertEquals("one highlighted 4", next(told), "and stops at the end");
    }

    @Test
    void itsCrossClosesItAndItsTopDragsIt() throws Exception {
        var at = open();
        mouse(Kind.down, at.x() + 50, at.y() + 10);
        mouse(Kind.move, at.x() + 80, at.y() + 15);
        assertEquals("moved " + (at.x() + 30) + " " + (at.y() + 5), next(screen.told));
        mouse(Kind.up, at.x() + 80, at.y() + 15);
        var x = at.x() + 30 + at.width() - 20;
        var y = at.y() + 5 + 20;
        mouse(Kind.down, x, y);
        mouse(Kind.up, x, y);
        assertEquals("one cancelled", next(told));
    }

    @Test
    void aClickBesideItClosesIt() throws Exception {
        open();
        assertTrue(screen.noticesOutside);
        mouse(Kind.outside, 5, 5);
        assertEquals("one cancelled", next(told));
        assertEquals("hidden", next(screen.told));
    }

    @Test
    void anotherListTakesItsPlaceAndTheFirstHearsNothingMore() throws Exception {
        open();
        list("two");
        assertEquals("hidden", next(screen.told));
        assertEquals("shown", next(screen.told));
        var at = screen.at;
        mouse(Kind.down, at.x() + 100, row(at, 0));
        assertEquals("two highlighted 0", next(told));
    }

    @Test
    void isClosedFromOutsideWithoutAWord() throws Exception {
        var list = list("one");
        assertEquals("shown", next(screen.told));
        list.highlight(4);
        assertEquals("shown", next(screen.told));
        list.close();
        assertEquals("hidden", next(screen.told));
        list("two");
        assertEquals("shown", next(screen.told));
        assertNull(told.poll());
    }

    @Test
    void tellsWhenItCannotBeShown() throws Exception {
        screen.available = false;
        list("one");
        assertEquals("one unavailable", next(told));
        screen.available = true;
        screen.fails = true;
        list("two");
        assertEquals("two unavailable", next(told));
        screen.fails = false;
        assertEquals("hidden", next(screen.told));
        list("three");
        assertEquals("shown", next(screen.told));
    }
}
