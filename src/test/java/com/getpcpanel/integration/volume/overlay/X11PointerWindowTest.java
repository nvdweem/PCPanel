package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.overlay.PointerWindow.Input;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Kind;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;

import dev.niels.x11.X11PictureWindow.MouseEvent;

class X11PointerWindowTest {
    @Test
    void readsTheButtonsAndTheWheel() {
        assertEquals(List.of(new Input(Kind.down, 1, 2), new Input(Kind.move, 3, 4), new Input(Kind.up, 3, 4)),
                read(new MouseEvent(1, true, 1, 2, false), new MouseEvent(0, false, 3, 4, true), new MouseEvent(1, false, 3, 4, true)));
        assertEquals(List.of(new Input(Kind.scroll, 1, 2, 1), new Input(Kind.scroll, 1, 2, -1)),
                read(new MouseEvent(4, true, 1, 2, false), new MouseEvent(4, false, 1, 2, false), new MouseEvent(5, true, 1, 2, false), new MouseEvent(5, false, 1, 2, false)));
        assertEquals(List.of(new Input(Kind.menu, 1, 2)), read(new MouseEvent(3, true, 1, 2, false), new MouseEvent(3, false, 1, 2, false)));
    }

    @Test
    void aReleaseTheDesktopKeptIsALostMouse() {
        assertEquals(List.of(new Input(Kind.down, 1, 2), new Input(Kind.lost, 5, 6), new Input(Kind.move, 5, 6)),
                read(new MouseEvent(1, true, 1, 2, false), new MouseEvent(0, false, 5, 6, false)));
    }

    private static List<Input> read(MouseEvent... events) {
        var window = new X11PointerWindow();
        var inputs = new ArrayList<Input>();
        for (var event : events) {
            window.read(event, inputs);
        }
        return inputs;
    }

    @Test
    void kwinsPlaceOfTheMouseIsInUnits() {
        assertEquals(new Point(1500, 300), X11PointerWindow.location("x:1000 y:200 screen:0 window:{abc}", 1.5f));
        assertEquals(new Point(-10, 20), X11PointerWindow.location("x:-10.25 y:20.5 screen:0", 1));
        assertNull(X11PointerWindow.location("", 1));
    }
}
