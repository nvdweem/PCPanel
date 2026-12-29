package com.getpcpanel.integration.volume.overlay;

import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.getpcpanel.util.image.Canvas;

/** One thing to show: what it says, where it goes, and its picture, which is only drawn for a surface that asks for it. */
final class OverlayFrame implements AutoCloseable {
    private final OverlayContent content;
    private final OverlayPlace place;
    private final Supplier<Canvas> draw;
    @Nullable private Canvas picture;

    OverlayFrame(OverlayContent content, OverlayPlace place, Supplier<Canvas> draw) {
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
        if (picture == null) {
            picture = draw.get();
        }
        return picture;
    }

    @Override
    public void close() {
        if (picture != null) {
            picture.close();
        }
    }
}
