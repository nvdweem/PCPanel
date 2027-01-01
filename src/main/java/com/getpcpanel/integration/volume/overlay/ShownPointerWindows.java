package com.getpcpanel.integration.volume.overlay;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;

/** Where PCPanel's own {@link PointerWindow}s are now, so that a click on one of them is no click outside another. */
final class ShownPointerWindows {
    private static final Map<PointerWindow, Rect> shown = new ConcurrentHashMap<>();

    private ShownPointerWindows() {
    }

    static void at(PointerWindow window, Rect place) {
        shown.put(window, place);
    }

    static void gone(PointerWindow window) {
        shown.remove(window);
    }

    static List<Rect> places() {
        return List.copyOf(shown.values());
    }

    static boolean isAt(int x, int y) {
        return shown.values().stream().anyMatch(at -> x >= at.x() && y >= at.y() && x < at.x() + at.width() && y < at.y() + at.height());
    }
}
