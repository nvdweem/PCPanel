package com.getpcpanel.integration.volume.overlay;

/**
 * One thing to show: what it says, where it goes, and its picture, which is only drawn for a surface that asks for it.
 *
 * @param pictureOnly whether the content says too little without the picture, so a surface that doesn't show pictures can't take it
 */
record OverlayFrame(OverlayContent content, OverlayPlace place, Drawing drawing, boolean pictureOnly) {
    /** Draws with {@code scale} pixels to a unit, for a screen with this many units free. */
    interface Drawing {
        OverlayPicture draw(float scale, int roomWidth, int roomHeight);
    }

    /** The picture for a screen with this many pixels to each of its units, and {@code roomWidth} by {@code roomHeight} units free. */
    OverlayPicture picture(float scale, int roomWidth, int roomHeight) {
        return drawing.draw(scale, roomWidth, roomHeight);
    }
}
