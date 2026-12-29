package dev.niels.x11;

/** A monitor's place, or that of a part of it, on the X screen, which spans all monitors. {@code name} is its connector's, such as {@code DP-1}. */
public record X11Monitor(String name, int x, int y, int width, int height, boolean primary) {
}
