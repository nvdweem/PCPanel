package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/** Request body for adding a PCPanel Maple: its serial port and an optional display name. */
public record AddMapleDeviceDto(
        String port,
        @Nullable String name
) {
}
