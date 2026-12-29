package com.getpcpanel.integration.volume.command;

import org.apache.commons.lang3.StringUtils;
import javax.annotation.Nullable;

import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.LevelReadable;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.MuteType;

import lombok.Getter;
import lombok.ToString;

@Getter
@ToString(callSuper = true)
@JsonTypeName("volume.device")
@CommandMeta(label = "Device volume", category = CommandCategory.audio, kinds = {CommandKind.dial}, icon = "speaker", legacyIds = {"com.getpcpanel.commands.command.CommandVolumeDevice"})
public class CommandVolumeDevice extends CommandVolume implements DialAction, LevelReadable {
    private final String deviceId;
    private final boolean unMuteOnVolumeChange;
    private final boolean muteAtZero;
    private final DialCommandParams dialParams;

    @JsonCreator
    public CommandVolumeDevice(
            @JsonProperty("deviceId") String deviceId,
            @JsonProperty("unMuteOnVolumeChange") @JsonAlias("isUnMuteOnVolumeChange") boolean unMuteOnVolumeChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") DialCommandParams dialParams) {
        this.deviceId = deviceId;
        this.unMuteOnVolumeChange = unMuteOnVolumeChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandVolumeDevice(String deviceId, boolean unMuteOnVolumeChange, DialCommandParams dialParams) {
        this(deviceId, unMuteOnVolumeChange, false, dialParams);
    }

    @Override
    public void execute(DialActionParameters context) {
        var level = context.dial().getValue(this, 0, 1);
        var muted = mute().mutedAt(level, context.initial());
        if (muted != null) {
            getSndCtrl().muteDevice(deviceId, muted ? MuteType.mute : MuteType.unmute);
        }
        getSndCtrl().setDeviceVolume(deviceId, level);
    }

    @Override
    @Nullable
    public Float readLevel() {
        var snd = getSndCtrl();
        var device = snd.getDevice(snd.defaultDeviceOnEmpty(deviceId));
        return device == null ? null : device.volume();
    }

    @Override
    public String buildLabel() {
        var snd = getSndCtrl();
        var device = snd.getDevice(snd.defaultDeviceOnEmpty(deviceId));
        return device == null ? "" : shortName(device.name());
    }

    /** The device's own name, without the hardware Windows puts behind it: {@code Speakers (Realtek(R) Audio)} is {@code Speakers}. */
    static String shortName(@Nullable String name) {
        var text = StringUtils.defaultString(name).strip();
        var at = text.endsWith(")") ? text.indexOf(" (") : -1;
        return at > 0 ? text.substring(0, at).strip() : text;
    }

    @Override
    public boolean unmutesOnChange() {
        return mute().unmutes();
    }

    private VolumeMute mute() {
        return VolumeMute.of(unMuteOnVolumeChange, muteAtZero);
    }
}
