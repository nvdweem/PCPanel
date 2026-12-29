package com.getpcpanel.integration.volume.overlay;

/**
 * A way to put the overlay on the screen: above everything else, letting clicks through, without taking the focus. The
 * {@link OverlayPresenter} tries those of a system in order and does the timing, so a surface only shows what it is given.
 * Except for {@link #available()}, all calls come from the presenter's thread.
 */
interface OverlaySurface {
    /** Whether this can work in the current session at all. Any thread. */
    boolean available();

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

    /** Called every few milliseconds while this shows something, for what its window needs meanwhile. */
    default void idle() throws Exception {
    }
}
