package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;

/**
 * Uses the real window of a list with the system's own mouse: the wheel, a click on a row, its cross, a click beside it, and dragging it, and that the
 * program in front stays in front. It takes over the mouse, so it only runs with {@code -Dpcpanel.picklisttest=true}. The screenshots
 * stay in {@code target/pick-list-desktop}.
 */
@EnabledIfSystemProperty(named = "pcpanel.picklisttest", matches = "true")
class PickListDesktopTest extends DesktopWindowTest {
    private Point at;
    private float units;

    PickListDesktopTest() {
        super(Path.of("target", "pick-list-desktop"), PickListApp.class);
    }

    private void open() throws Exception {
        send("open");
        units = Float.parseFloat(next("scale").split(" ")[1]);
        place(next("at"));
        Thread.sleep(300);
    }

    private void place(String line) {
        at = new Point(Integer.parseInt(line.split(" ")[1]), Integer.parseInt(line.split(" ")[2]));
    }

    private void to(int x, int y) throws Exception {
        mouse.to(at.x() + Math.round(x * units), at.y() + Math.round(y * units));
    }

    /** The middle of the row that is this far down among those shown. */
    private void toRow(int place) throws Exception {
        to(PickListPicture.WIDTH / 2, PickListPicture.HEADER + place * PickListPicture.ROW + PickListPicture.ROW / 2);
    }

    private void click() throws Exception {
        mouse.down();
        mouse.up();
    }

    @Test
    void isUsedWithTheMouseAndLeavesTheFocusAlone() throws Exception {
        var front = mouse.front();
        open();
        shot("open");
        toRow(3);
        mouse.scroll(-1);
        assertEquals("highlighted 3", next("highlighted"));
        send("highlight 6");
        Thread.sleep(300);
        shot("turned");
        assertEquals(front, mouse.front(), "the wheel leaves the focus");
        toRow(4);
        click();
        assertEquals("highlighted 4", next("highlighted"));
        assertEquals("chosen 4", next("chosen"));
        Thread.sleep(300);
        shot("chosen");
        assertEquals(front, mouse.front(), "a click leaves the focus");

        open();
        var before = at;
        to(60, 12);
        mouse.down();
        for (var i = 1; i <= 20; i++) {
            mouse.to(before.x() + Math.round(60 * units) + i * 3, before.y() + Math.round(12 * units) + i);
            Thread.sleep(10);
        }
        mouse.up();
        Thread.sleep(300);
        for (var line = told.poll(); line != null; line = told.poll()) {
            if (line.startsWith("at ")) {
                place(line);
            }
        }
        assertEquals(before.x() + 60, at.x(), 1, "moved along");
        assertEquals(before.y() + 20, at.y(), 1, "moved along");
        send("highlight 19");
        Thread.sleep(300);
        shot("moved and at the end");
        to(PickListPicture.WIDTH - 26, 26);
        click();
        next("cancelled");
        Thread.sleep(300);
        shot("closed");
        assertEquals(front, mouse.front(), "closing leaves the focus");

        open();
        mouse.to(at.x() - 40, at.y() + 40);
        Thread.sleep(200);
        mouse.down();
        Thread.sleep(80); // as long as a hand takes
        mouse.up();
        next("cancelled");
        open();
        Thread.sleep(500);
        assertTrue(told.stream().noneMatch("cancelled"::equals), "the click before it opened counts for nothing");
    }
}
