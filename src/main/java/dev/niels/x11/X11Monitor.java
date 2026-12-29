package dev.niels.x11;

/** A monitor's place on the X screen, which spans all monitors. */
public record X11Monitor(int x, int y, int width, int height, boolean primary) {
}
