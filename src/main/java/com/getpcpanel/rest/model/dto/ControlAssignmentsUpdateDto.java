package com.getpcpanel.rest.model.dto;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.KnobSetting;

import jakarta.annotation.Nullable;

public record ControlAssignmentsUpdateDto(
        @Nullable Commands analog,
        @Nullable Commands button,
        @Nullable Commands dblButton,
        @Nullable Commands releaseButton,
        @Nullable Commands holdButton,
        @Nullable KnobSetting knobSetting,
        /** The control's further banks, replacing what it has; an empty list removes them. */
        @Nullable ControlBanks banks
) {
}
