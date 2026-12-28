package com.getpcpanel.integration.sonar.command;

import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.commands.command.LevelReadable;
import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.sonar.SonarMixSelection;
import com.getpcpanel.integration.sonar.SonarService;

import re.walk.sonar.model.SonarChannel;
import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;

@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("sonar.volume")
@CommandMeta(label = "SteelSeries Sonar — volume", category = CommandCategory.integration, kinds = { CommandKind.dial }, integration = "sonar", icon = "volume")
public final class CommandSonarVolume extends CommandSonar implements DialAction, LevelReadable {
    private final boolean unMuteOnVolumeChange;
    private final boolean muteAtZero;
    @Nullable private final DialCommandParams dialParams;

    @JsonCreator
    public CommandSonarVolume(
            @JsonProperty("channel") SonarChannel channel,
            @JsonProperty("mix") SonarMixSelection mix,
            @JsonProperty("unMuteOnVolumeChange") boolean unMuteOnVolumeChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") @Nullable DialCommandParams dialParams) {
        super(channel, mix);
        this.unMuteOnVolumeChange = unMuteOnVolumeChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandSonarVolume(SonarChannel channel, SonarMixSelection mix, boolean unMuteOnVolumeChange, @Nullable DialCommandParams dialParams) {
        this(channel, mix, unMuteOnVolumeChange, false, dialParams);
    }

    @Override
    public String buildLabel() {
        return String.valueOf(getChannel());
    }

    /** The level of the selection's first mix, as Sonar last reported it. */
    @Nullable
    @Override
    public Float readLevel() {
        var service = getSonarService();
        if (!service.isReady()) {
            return null;
        }
        return service.level(getChannel(), getMix().mixes().getFirst()).map(l -> (float) l.volume()).orElse(null);
    }

    @Override
    public void execute(DialActionParameters context) {
        var service = getSonarService();
        if (!service.isReady()) {
            log.debug("Not sending, Sonar is not ready");
            return;
        }
        // Already curve-, trim- and invert-adjusted, and Sonar wants 0..1 — so no scaling of our own.
        var value = context.dial().getValue(this, 0, 1);
        var muted = mute().mutedAt(value, context.initial());
        if (muted != null) {
            setMuteOfMixes(service, muted);
        }
        service.setVolume(getChannel(), getMix(), value);
    }

    /**
     * Writes only to a mix known to have the other mute, so a sweep sends no mute write per tick: a write updates
     * the cache at once, and an unread mix is left alone rather than guessed at. Checked per mix, since
     * {@link SonarMixSelection#both} reads as muted only when both mixes are. In Classic mode both mixes are
     * one route, so the second check already sees the first write.
     */
    private void setMuteOfMixes(SonarService service, boolean muted) {
        for (var mix : getMix().mixes()) {
            var now = service.mutedOrNull(getChannel(), mix);
            if (now != null && now != muted) {
                service.setMute(getChannel(), mix, muted);
            }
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
