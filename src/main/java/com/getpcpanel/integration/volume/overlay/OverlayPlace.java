package com.getpcpanel.integration.volume.overlay;

/**
 * Where the overlay goes in the part of a screen that taskbars, menu bars and the like leave free: at an edge, a corner or
 * the middle, {@code padding} pixels from the edges.
 */
record OverlayPlace(OverlayPosition position, int padding) {
    record Rect(int x, int y, int width, int height) {
    }

    /** The same place on a screen measured in pixels, with this many to each unit. */
    OverlayPlace scaled(float scale) {
        return new OverlayPlace(position, Math.round(padding * scale));
    }

    /** The overlay's place, of the given size, in the free part of a screen. */
    Rect in(Rect free, int width, int height) {
        var x = switch (position) {
            case topLeft, middleLeft, bottomLeft -> padding;
            case topMiddle, middleMiddle, bottomMiddle -> free.width() / 2 - width / 2;
            case topRight, middleRight, bottomRight -> free.width() - width - padding;
        };
        var y = switch (position) {
            case topLeft, topMiddle, topRight -> padding;
            case middleLeft, middleMiddle, middleRight -> free.height() / 2 - height / 2;
            case bottomLeft, bottomMiddle, bottomRight -> free.height() - height - padding;
        };
        return new Rect(free.x() + x, free.y() + y, width, height);
    }
}
