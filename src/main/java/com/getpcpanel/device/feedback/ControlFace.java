package com.getpcpanel.device.feedback;

import javax.annotation.Nullable;

/**
 * What a button of a virtual device has on it in place of what its template prints there: an icon, by the name the UI knows
 * it by, or a text.
 */
public record ControlFace(@Nullable String icon, @Nullable String text) {
    @Override
    public String toString() {
        return icon != null ? "icon " + icon : String.valueOf(text);
    }
}
