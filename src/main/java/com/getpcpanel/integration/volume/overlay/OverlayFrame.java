package com.getpcpanel.integration.volume.overlay;

import javax.annotation.Nullable;

import com.getpcpanel.util.image.Canvas;

/** One thing to show: what it says, where it goes, and its picture, which is only drawn for a surface that asks for it. */
final class OverlayFrame implements AutoCloseable {
    /** Draws with {@code scale} pixels to a unit, for a screen with this many units free. */
    interface Drawing {
        Canvas draw(float scale, int roomWidth, int roomHeight);
    }

    private final OverlayContent content;
    private final OverlayPlace place;
    private final Drawing draw;
    private final boolean pictureOnly;
    @Nullable private Canvas picture;
    private float scale;

    OverlayFrame(OverlayContent content, OverlayPlace place, Drawing draw, boolean pictureOnly) {
        this.content = content;
        this.place = place;
        this.draw = draw;
        this.pictureOnly = pictureOnly;
    }

    OverlayContent content() {
        return content;
    }

    OverlayPlace place() {
        return place;
    }

    /** Whether the content says too little without the picture, so a surface that doesn't show pictures can't take it. */
    boolean pictureOnly() {
        return pictureOnly;
    }

    /**
     * The picture for a screen with this many pixels to each of its units, as {@link Canvas#pixelWidth()} tells, and
     * {@code roomWidth} by {@code roomHeight} units free.
     */
    Canvas picture(float scale, int roomWidth, int roomHeight) {
        if (picture == null || this.scale != scale) {
            close();
            picture = draw.draw(scale, roomWidth, roomHeight);
            this.scale = scale;
        }
        return picture;
    }

    @Override
    public void close() {
        if (picture != null) {
            picture.close();
            picture = null;
        }
    }
}
