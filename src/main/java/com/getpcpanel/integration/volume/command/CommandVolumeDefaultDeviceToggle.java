package com.getpcpanel.integration.volume.command;

import com.getpcpanel.commands.command.ButtonAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.DataFlow;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("volume.default-device-toggle")
@CommandMeta(label = "Cycle default device", category = CommandCategory.audio, kinds = {CommandKind.button}, icon = "refresh", legacyIds = {"com.getpcpanel.commands.command.CommandVolumeDefaultDeviceToggle"})
public class CommandVolumeDefaultDeviceToggle extends CommandVolume implements ButtonAction {
    private final List<String> devices;
    private int currentIdx = -1; // The device set last (-1: none yet), for when the current one is not in the list

    @JsonCreator
    public CommandVolumeDefaultDeviceToggle(@JsonProperty("devices") List<String> devices) {
        this.devices = Objects.requireNonNullElseGet(devices, ArrayList::new);
    }

    @Override
    public void execute() {
        if (devices.isEmpty()) {
            return;
        }
        var firstDevice = firstAudioDevice(); // To determine the type (input/output)
        var currentDevice = currentAudioDevice(firstDevice.map(AudioDevice::dataflow).map(df -> df == DataFlow.dfRender).orElse(true));
        currentIdx = (currentDevice.map(AudioDevice::id).map(devices::indexOf).filter(idx -> idx != -1).orElse(currentIdx) + 1) % devices.size();

        var nextDeviceId = devices.get(currentIdx);
        getSndCtrl().setDefaultDevice(nextDeviceId);
        var name = getOverlayText();
        if (name != null) {
            fireFeedback("Default: " + name);
        }
    }

    @Override
    public @Nullable String getOverlayText() {
        if (currentIdx >= 0 && currentIdx < devices.size()) {
            var targetDevice = getSndCtrl().getDevicesMap().get(devices.get(currentIdx));
            if (targetDevice != null) {
                return targetDevice.name();
            }
        }
        return null;
    }

    @Override
    public String buildLabel() {
        return String.valueOf(devices.size());
    }

    private Optional<AudioDevice> firstAudioDevice() {
        return StreamEx.of(devices).map(getSndCtrl().getDevicesMap()::get).nonNull().findFirst();
    }

    private Optional<AudioDevice> currentAudioDevice(boolean output) {
        var sndCtrl = getSndCtrl();
        return Optional.ofNullable(sndCtrl.getDevice(output ? sndCtrl.defaultPlayer() : sndCtrl.defaultRecorder()));
    }
}
