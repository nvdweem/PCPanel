package com.getpcpanel.integration.volume.overlay;

import com.getpcpanel.profile.Save;

/**
 * Abstraction over the on-screen volume overlay window.
 *
 * <p>Two implementations exist:
 * <ul>
 *   <li>{@link Win32VolumeOverlay} – a JNA-backed Win32 layered window drawn with GDI+, used on Windows.</li>
 *   <li>{@link NoOpOverlayWindow} – a disabled overlay, used where there is no overlay of our own.</li>
 * </ul>
 *
 * Implementations are responsible for marshaling work onto their own UI thread.
 */
public interface OverlayWindow {
    /** Render the overlay for the given content and make it visible (auto-hides). */
    void show(OverlayContent content);

    /** Apply persisted styling (colors, sizes, number visibility). */
    void setStyles(Save save);

    /** Position the overlay's top-left corner at the given screen coordinates. */
    void setLocation(int x, int y);

    int getWidth();

    int getHeight();

    /** The size of the primary screen, used to position the overlay. */
    ScreenSize getScreenSize();
}
