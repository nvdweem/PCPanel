package com.getpcpanel.profile.setup.dto;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.profile.dto.NotificationAlert;

/**
 * The conditions and notifications that were copied from a control.
 *
 * @param kind what shows them, as the UI tells controls apart: color, onoff, display, level or meter
 */
public record CopiedLook(@Nullable String kind, List<NotificationAlert> lines) {
    public static final CopiedLook NONE = new CopiedLook(null, List.of());

    public CopiedLook {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }
}
