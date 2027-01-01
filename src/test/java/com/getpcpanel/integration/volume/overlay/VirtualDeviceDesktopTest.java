package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;
import com.getpcpanel.profile.Save;

/**
 * Uses the real window of a virtual device with the system's own mouse: a press, a drag that ends outside the window, the wheel over
 * a window that isn't in front, the right button, dragging the window and its cross, and that the program in front stays in front. It takes over the mouse, so it only
 * runs with {@code -Dpcpanel.virtualdevicetest=true}; Linux needs an X server and xdotool, macOS the Accessibility and Screen Recording permissions.
 * The screenshots stay in {@code target/virtual-device-desktop}.
 */
@EnabledIfSystemProperty(named = "pcpanel.virtualdevicetest", matches = "true")
class VirtualDeviceDesktopTest extends DesktopWindowTest {
    private static final Path SHOTS = Path.of("target", "virtual-device-desktop");

    private Point at;
    private VirtualDevicePicture picture;
    private float perPixel;

    VirtualDeviceDesktopTest() {
        super(SHOTS, VirtualDeviceApp.class);
    }

    @BeforeEach
    void openIt() throws Exception {
        open("mouse");
    }

    private void open(String place) throws Exception {
        send("open " + place);
        var scales = next("scale").split(" ");
        perPixel = 1 / (Float.parseFloat(scales[2]) / Float.parseFloat(scales[1]));
        picture = new VirtualDevicePicture("Desk mixer", VirtualDeviceApp.template(), OverlayColors.ofControls(new Save()), "Segoe UI", 1, Float.parseFloat(scales[2]),
                new OverlayPlace.Rect(0, 0, 100_000, 100_000));
        place(next("at"));
    }

    private void place(String line) {
        at = new Point(Integer.parseInt(line.split(" ")[1]), Integer.parseInt(line.split(" ")[2]));
    }

    @Test
    void isUsedWithTheMouseAndLeavesTheFocusAlone() throws Exception {
        var front = mouse.front();
        System.out.println("in front: " + front);
        shot("open");

        var mute = control("mute");
        mouse.to(mute.x(), mute.y());
        mouse.down();
        assertEquals("mute press", next("mute"));
        Thread.sleep(200);
        mouse.up();
        assertEquals("mute release", next("mute"));
        assertEquals(front, mouse.front(), "a click leaves the focus");

        var fader = control("fader");
        mouse.to(fader.x(), fader.y());
        mouse.down();
        assertEquals("fader grab", next("fader"));
        send("frames");
        next("frames");
        var began = System.nanoTime();
        var way = new ArrayList<Point>();
        for (var i = 1; i <= 300; i++) { // up and down, and out of the window to the left
            way.add(new Point(Math.max(fader.x() - i * 2, 2), fader.y() - (int) (100 * Math.sin(i / 10d))));
        }
        mouse.along(way);
        send("frames");
        var drawn = Integer.parseInt(next("frames").split(" ")[1]);
        var millis = (System.nanoTime() - began) / 1_000_000;
        System.out.println("drew " + drawn + " pictures in " + millis + " ms: " + drawn * 1000L / millis + " a second");
        assertTrue(drawn >= 10, "is drawn along the way, however slow the machine: " + drawn + " in " + millis + " ms");
        shot("dragged");
        mouse.up();
        assertEquals("fader letGo", last("fader", "letGo"));
        mouse.to(fader.x(), fader.y() + 60);
        Thread.sleep(300);
        assertTrue(told.stream().noneMatch(line -> line.startsWith("fader")), "let go once: " + told);

        mouse.scroll(1);
        assertTrue(next("fader").startsWith("fader move "));
        assertEquals(front, mouse.front(), "the wheel leaves the focus");

        mouse.to(mute.x(), mute.y());
        mouse.rightClick();
        assertEquals("mute opens", next("mute"));
        assertEquals(front, mouse.front(), "the right button leaves the focus");

        var before = at;
        mouse.to(before.x() + 100, before.y() + 10);
        mouse.down();
        for (var i = 1; i <= 20; i++) {
            mouse.to(before.x() + 100 - i * 2, before.y() + 10 - i);
            Thread.sleep(10);
        }
        Thread.sleep(300);
        mouse.up();
        Thread.sleep(300);
        for (var line = told.poll(); line != null; line = told.poll()) {
            if (line.startsWith("at ")) {
                place(line);
            }
        }
        assertEquals(before.x() - 40, at.x(), 1, "moved along");
        assertEquals(before.y() - 20, at.y(), 1, "moved along");
        shot("moved");
        var moved = at;

        send("size");
        var opened = next("size").split(" "); // on a low screen less than its usual size
        var corner = new Point(at.x() + Integer.parseInt(opened[1]) - 9, at.y() + Integer.parseInt(opened[2]) - 9);
        mouse.to(corner.x(), corner.y());
        mouse.down();
        for (var i = 1; i <= 20; i++) {
            mouse.to(corner.x() - i * 5, corner.y() - i * 5);
            Thread.sleep(10);
        }
        Thread.sleep(300);
        shot("smaller");
        send("size");
        var smaller = next("size").split(" ");
        assertEquals(Integer.parseInt(opened[1]) - 100, Integer.parseInt(smaller[1]), 40, "follows its corner");
        for (var i = 20; i >= 0; i--) {
            mouse.to(corner.x() - i * 5, corner.y() - i * 5);
            Thread.sleep(10);
        }
        mouse.up();
        Thread.sleep(300);
        send("size");
        assertEquals(Integer.parseInt(opened[1]), Integer.parseInt(next("size").split(" ")[1]), 2, "and back");
        assertEquals(front, mouse.front(), "changing its size leaves the focus");

        mouse.to(at.x() + Math.round(picture.width() * perPixel) - 14, at.y() + 14);
        mouse.down();
        mouse.up();
        next("closed");
        Thread.sleep(500);
        shot("closed");
        assertEquals(front, mouse.front(), "closing leaves the focus");

        send("frames");
        next("frames");
        open("last");
        assertEquals(moved.x(), at.x(), 2, "opens where it was left");
        assertEquals(moved.y(), at.y(), 2, "opens where it was left");
    }

    /** The middle of a control on the screen. */
    private Point control(String id) {
        var left = Integer.MAX_VALUE;
        var top = Integer.MAX_VALUE;
        var right = 0;
        var bottom = 0;
        for (var y = 0; y < picture.height(); y += 2) {
            for (var x = 0; x < picture.width(); x += 2) {
                var control = picture.at(x, y).control();
                if (control != null && control.id().equals(id)) {
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x);
                    bottom = Math.max(bottom, y);
                }
            }
        }
        return new Point(at.x() + Math.round((left + right) / 2f * perPixel), at.y() + Math.round((top + bottom) / 2f * perPixel));
    }
}
