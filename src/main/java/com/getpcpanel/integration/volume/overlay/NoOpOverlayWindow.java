package com.getpcpanel.integration.volume.overlay;

import com.getpcpanel.profile.Save;

/**
 * Overlay implementation that does nothing, used where PCPanel draws no overlay of its own. The on-screen volume
 * overlay is a Win32 layered window on Windows, and the desktop's own OSD on Linux.
 */
class NoOpOverlayWindow implements OverlayWindow {
    @Override
    public void show(OverlayContent content) {
        // no overlay on macOS
    }

    @Override
    public void setStyles(Save save) {
        // no styling without an overlay
    }

    @Override
    public void setLocation(int x, int y) {
        // nothing to position
    }

    @Override
    public int getWidth() {
        return 0;
    }

    @Override
    public int getHeight() {
        return 0;
    }

    @Override
    public ScreenSize getScreenSize() {
        return new ScreenSize(0, 0);
    }
}
