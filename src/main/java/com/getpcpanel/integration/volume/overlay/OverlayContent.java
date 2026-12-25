package com.getpcpanel.integration.volume.overlay;

import com.getpcpanel.util.image.ArgbImage;

import javax.annotation.Nullable;

/**
 * What the overlay should show for one trigger: the value (0..1, or a negative value for no bar), an optional icon, the
 * controlled-target name, an optional bar color sourced from the control's light (a CSS/hex
 * string, or {@code null} to use the configured bar color — set only when "bar follows light" is on), and the
 * soft-takeover point (0..1) a line marks on the bar, or a negative value for none.
 */
public record OverlayContent(float value, @Nullable ArgbImage icon, String name, @Nullable String barColorCss, float marker) {
    public OverlayContent(float value, @Nullable ArgbImage icon, String name, @Nullable String barColorCss) {
        this(value, icon, name, barColorCss, -1);
    }

    public static OverlayContent of(float value) {
        return new OverlayContent(value, null, "", null);
    }
}
