package com.getpcpanel.rest.model.dto;

import java.util.List;
import java.util.Map;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.OutputSetting;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Snapshot of the currently active profile — all assignment data the frontend
 * needs to render the device page without any additional HTTP calls.
 */
@RegisterForReflection
public record ProfileSnapshotDto(
        String name,
        Map<Integer, Commands> dialData,
        Map<Integer, Commands> buttonData,
        Map<Integer, Commands> dblButtonData,
        Map<Integer, Commands> releaseButtonData,
        Map<Integer, Commands> holdButtonData,
        Map<Integer, KnobSetting> knobSettings,
        Map<Integer, OutputSetting> outputData,
        Map<Integer, ControlBanks> banks,
        // The profile's banks in order (ProfileBanks.order).
        List<String> bankOrder,
        // The notifications of each control on this profile only, by control (knob:<n>, slider:<n>, logo, control:<index>).
        Map<String, List<NotificationAlert>> notifications
) {
    public static ProfileSnapshotDto from(Profile profile) {
        return new ProfileSnapshotDto(
                profile.getName(),
                profile.getDialData(),
                profile.getButtonData(),
                profile.getDblButtonData(),
                profile.getReleaseButtonData(),
                profile.getHoldButtonData(),
                profile.getKnobSettings(),
                profile.getOutputData(),
                profile.getBanks(),
                ProfileBanks.order(profile),
                profile.getNotifications()
        );
    }
}
