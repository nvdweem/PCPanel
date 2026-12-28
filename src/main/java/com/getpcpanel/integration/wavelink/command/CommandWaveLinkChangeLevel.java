package com.getpcpanel.integration.wavelink.command;

import dev.niels.wavelink.impl.model.WaveLinkOutputDevice;
import dev.niels.wavelink.impl.model.WaveLinkMix;
import dev.niels.wavelink.impl.model.WaveLinkInputDevice;
import dev.niels.wavelink.impl.model.WaveLinkGain;
import dev.niels.wavelink.impl.model.WaveLinkChannel;
import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.commands.command.LevelReadable;
import java.util.Optional;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.commands.command.DialAction;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;

@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("wavelink.change-level")
@CommandMeta(label = "Wave Link — level", category = CommandCategory.integration, kinds = {CommandKind.dial}, integration = "wavelink", icon = "audio-lines", legacyIds = {"com.getpcpanel.wavelink.command.CommandWaveLinkChangeLevel"})
public final class CommandWaveLinkChangeLevel extends CommandWaveLinkChange implements DialAction, LevelReadable {
    private final boolean unMuteOnVolumeChange;
    private final boolean muteAtZero;
    @Nullable private final DialCommandParams dialParams;

    @JsonCreator
    public CommandWaveLinkChangeLevel(
            @JsonProperty("commandType") WaveLinkCommandTarget commandType,
            @JsonProperty("id1") @Nullable String id1,
            @JsonProperty("id2") @Nullable String id2,
            @JsonProperty("unMuteOnVolumeChange") boolean unMuteOnVolumeChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") @Nullable DialCommandParams dialParams) {
        super(commandType, id1, id2);
        this.unMuteOnVolumeChange = unMuteOnVolumeChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandWaveLinkChangeLevel(WaveLinkCommandTarget commandType, @Nullable String id1, @Nullable String id2, @Nullable DialCommandParams dialParams) {
        this(commandType, id1, id2, false, false, dialParams);
    }

    @Override
    public String buildLabel() {
        return StringUtils.defaultString(targetName());
    }

    @Nullable
    @Override
    public Float readLevel() {
        var service = getWaveLinkService();
        if (!service.isReady() || StringUtils.isBlank(getId1())) {
            return null;
        }
        return levelOf(getCommandType(), getId1(), getId2(), service.getChannels(), service.getMixes(), service.getOutputDevices(), service.getInputDevices());
    }

    /** The level Wave Link holds for the target, in the 0..1 a dial sets; null when it holds none. */
    @Nullable
    static Float levelOf(WaveLinkCommandTarget type, String id1, @Nullable String id2, Map<String, WaveLinkChannel> channels,
            Map<String, WaveLinkMix> mixes, Map<String, WaveLinkOutputDevice> outputs, Map<String, WaveLinkInputDevice> inputs) {
        Double level = switch (type) {
            case Channel -> Optional.ofNullable(channels.get(id1)).map(WaveLinkChannel::level).orElse(null);
            case Mix -> Optional.ofNullable(channels.get(id1)).flatMap(c -> id2 == null ? Optional.empty() : c.findMix(id2)).map(WaveLinkMix::level).orElse(null);
            case MixMaster -> Optional.ofNullable(mixes.get(id1)).map(WaveLinkMix::level).orElse(null);
            case Output -> Optional.ofNullable(outputs.get(id1)).map(WaveLinkOutputDevice::outputs).filter(l -> !l.isEmpty())
                                   .map(l -> l.getFirst().level()).orElse(null);
            case Input -> Optional.ofNullable(inputs.get(id1)).map(WaveLinkInputDevice::inputs).filter(l -> !l.isEmpty())
                                  .map(l -> l.getFirst().gain()).map(WaveLinkGain::value).orElse(null);
        };
        return level == null ? null : (float) Math.clamp(level, 0d, 1d);
    }

    @Override
    public void execute(DialActionParameters context) {
        var service = getWaveLinkService();
        if (!service.isReady()) {
            log.warn("Not sending command, Wave Link is not ready (connected={}, handshake completed={})", service.isConnected(), service.isInitialized());
            return;
        }
        if (StringUtils.isBlank(getId1())) {
            log.warn("No id specified");
            return;
        }
        var level = context.dial().getValue(this, 0, 1);
        var value = (double) level;
        // Wave Link's level 0 is about -60 dB, not silence. The mute goes along in the same message on every reading: Wave
        // Link reports a mute back only later, so what it last reported can't tell whether a quick move needs to unmute.
        var muted = mute().mutedAt(level, context.initial());
        switch (getCommandType()) {
            case Input -> service.setInput(service.getInputFromId(getId1()), value, muted);
            case Channel -> service.setChannel(getId1(), value, muted);
            case Mix -> service.setChannel(getId1(), getId2(), value, muted);
            case MixMaster -> service.setMix(service.getMixFromId(getId1()), value, muted);
            case Output -> service.setOutput(service.getOutputFromId(getId1()), value, muted);
        }
    }

    @Override
    public boolean unmutesOnChange() {
        return mute().unmutes();
    }

    private VolumeMute mute() {
        return VolumeMute.of(unMuteOnVolumeChange, muteAtZero);
    }
}
