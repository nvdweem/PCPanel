package com.getpcpanel.integration.volume.overlay;

/** Where on a screen the overlay goes: at an edge, a corner or the middle, {@code padding} pixels from the edges. */
record OverlayPlace(OverlayPosition position, int padding) {
    record Rect(int x, int y, int width, int height) {
    }

    /** The overlay's place, of the given size, on a screen. */
    Rect on(Rect screen, int width, int height) {
        var x = switch (position) {
            case topLeft, middleLeft, bottomLeft -> padding;
            case topMiddle, middleMiddle, bottomMiddle -> screen.width() / 2 - width / 2;
            case topRight, middleRight, bottomRight -> screen.width() - width - padding;
        };
        var y = switch (position) {
            case topLeft, topMiddle, topRight -> padding;
            case middleLeft, middleMiddle, middleRight -> screen.height() / 2 - height / 2;
            case bottomLeft, bottomMiddle, bottomRight -> screen.height() - height - padding;
        };
        return new Rect(screen.x() + x, screen.y() + y, width, height);
    }
}
