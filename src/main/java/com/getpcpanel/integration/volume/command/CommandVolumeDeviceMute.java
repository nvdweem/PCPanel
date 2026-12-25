package com.getpcpanel.integration.volume.command;

import com.getpcpanel.commands.command.ButtonAction;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.volume.MuteFeedback;
import com.getpcpanel.integration.volume.platform.MuteType;

import lombok.Getter;
import lombok.ToString;

@Getter
@ToString(callSuper = true)
@JsonTypeName("volume.device-mute")
@CommandMeta(label = "Device mute", category = CommandCategory.audio, kinds = {CommandKind.button}, icon = "speaker-off", legacyIds = {"com.getpcpanel.commands.command.CommandVolumeDeviceMute"})
public class CommandVolumeDeviceMute extends CommandVolume implements ButtonAction {
    private final String deviceId;
    private final MuteType muteType;

    @JsonCreator
    public CommandVolumeDeviceMute(@JsonProperty("deviceId") String deviceId, @JsonProperty("muteType") MuteType muteType) {
        this.deviceId = deviceId;
        this.muteType = muteType;
    }

    @Override
    public void execute() {
        var snd = getSndCtrl();
        var feedback = feedback(() -> MuteFeedback.forDevice(snd.getDevice(snd.defaultDeviceOnEmpty(deviceId)), muteType));
        snd.muteDevice(deviceId, muteType);
        fireFeedback(feedback);
    }

    @Override
    public String buildLabel() {
        return String.valueOf(muteType);
    }
}
