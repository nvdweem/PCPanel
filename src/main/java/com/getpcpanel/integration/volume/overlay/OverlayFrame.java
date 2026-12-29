package com.getpcpanel.integration.volume.overlay;

import java.util.function.Function;

import javax.annotation.Nullable;

import com.getpcpanel.util.image.Canvas;

/** One thing to show: what it says, where it goes, and its picture, which is only drawn for a surface that asks for it. */
final class OverlayFrame implements AutoCloseable {
    private final OverlayContent content;
    private final OverlayPlace place;
    private final Function<Float, Canvas> draw;
    @Nullable private Canvas picture;
    private float scale;

    OverlayFrame(OverlayContent content, OverlayPlace place, Function<Float, Canvas> draw) {
        this.content = content;
        this.place = place;
        this.draw = draw;
    }

    OverlayContent content() {
        return content;
    }

    OverlayPlace place() {
        return place;
    }

    Canvas picture() {
        return picture(1);
    }

    /** The picture for a screen with this many pixels to each of its units, as {@link Canvas#pixelWidth()} tells. */
    Canvas picture(float scale) {
        if (picture == null || this.scale != scale) {
            close();
            picture = draw.apply(scale);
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
