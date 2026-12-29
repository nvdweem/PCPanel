package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;

class OverlayPlaceTest {
    private static final Rect FREE = new Rect(1000, 100, 800, 600);

    private static Rect at(OverlayPosition position) {
        return new OverlayPlace(position, 10).in(FREE, 200, 50);
    }

    @Test
    void keepsThePaddingFromTheEdgesOfWhatIsFree() {
        assertEquals(new Rect(1010, 110, 200, 50), at(OverlayPosition.topLeft));
        assertEquals(new Rect(1590, 640, 200, 50), at(OverlayPosition.bottomRight));
    }

    @Test
    void theMiddleHasNoPadding() {
        assertEquals(new Rect(1300, 375, 200, 50), at(OverlayPosition.middleMiddle));
        assertEquals(new Rect(1300, 110, 200, 50), at(OverlayPosition.topMiddle));
    }
}
