package com.getpcpanel.integration.volume.overlay;

import javax.annotation.Nullable;

import com.getpcpanel.util.image.ArgbImage;

/**
 * What the overlay should say for one trigger, whatever shows it.
 *
 * @param value       where the bar stands (0..1), on the scale the user chose for it; negative for no bar
 * @param position    where the control itself stands (0..1), for a desktop that draws the level its own way; negative for none
 * @param name        what is controlled, or what a button did
 * @param barColorCss the color of the control's light (CSS), when the bar follows it, else null
 * @param marker      the soft-takeover point a line marks on the bar (0..1); negative for none
 * @param seconds     how long it shows; null for the time in the settings
 */
public record OverlayContent(float value, float position, @Nullable ArgbImage icon, String name, @Nullable String barColorCss, float marker,
        @Nullable Integer seconds) {
    public OverlayContent(float value, @Nullable ArgbImage icon, String name, @Nullable String barColorCss) {
        this(value, value, icon, name, barColorCss, -1, null);
    }
}
