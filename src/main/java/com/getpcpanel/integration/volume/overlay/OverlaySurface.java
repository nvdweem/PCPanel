package com.getpcpanel.integration.volume.overlay;

import javax.annotation.Nullable;

/**
 * A way to put the overlay on the screen: above everything else, letting clicks through, without taking the focus. Only a
 * picture with something to point at may take clicks, where the system tells of the mouse no other way. The
 * {@link OverlayPresenter} tries those of a system in turn and does the timing, so a surface only shows what it is given.
 * Except for {@link #available()} and {@link #works()}, all calls come from the presenter's thread.
 */
interface OverlaySurface {
    /** Whether this can work in the current session at all. Any thread. */
    boolean available();

    /** Whether it is {@link #available()} and did not fail when last tried. Any thread. */
    default boolean works() {
        return available();
    }

    /** Whether the desktop draws the overlay in a look and place of its own, so the overlay's settings for those don't count. */
    default boolean drawnByDesktop() {
        return false;
    }

    /**
     * Shows this, in place of what it shows already. False when it can't at the moment; the next surface then gets it.
     * Whether it looks at the {@link OverlayFrame#picture() picture} or only at the content is up to the surface.
     */
    boolean show(OverlayFrame frame) throws Exception;

    void hide() throws Exception;

    /**
     * Where the mouse is on the picture that shows, one with something to point at.
     *
     * @param x       in pixels of the picture, as {@code y}
     * @param clicked whether a button was pressed on it since the last time this was asked
     */
    record Mouse(int x, int y, boolean clicked) {
    }

    /** Null while the mouse is elsewhere. */
    @Nullable
    default Mouse mouse() throws Exception {
        return null;
    }

    /** Called every few milliseconds while this shows something, for what its window needs meanwhile. */
    default void idle() throws Exception {
    }
}
