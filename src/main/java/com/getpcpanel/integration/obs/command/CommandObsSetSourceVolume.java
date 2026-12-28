package com.getpcpanel.integration.obs.command;

import org.apache.commons.lang3.StringUtils;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.integration.obs.OBS;

import lombok.Getter;
import lombok.ToString;

@Getter
@ToString(callSuper = true)
@JsonTypeName("obs.set-source-volume")
@CommandMeta(label = "OBS — source volume", category = CommandCategory.integration, kinds = {CommandKind.dial}, integration = "obs", icon = "mic", legacyIds = {"com.getpcpanel.commands.command.CommandObsSetSourceVolume"})
public class CommandObsSetSourceVolume extends CommandObs implements DialAction {
    private final String sourceName;
    private final boolean unMuteOnVolumeChange;
    private final boolean muteAtZero;
    private final DialCommandParams dialParams;

    @JsonCreator
    public CommandObsSetSourceVolume(
            @JsonProperty("sourceName") String sourceName,
            @JsonProperty("unMuteOnVolumeChange") boolean unMuteOnVolumeChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") DialCommandParams dialParams) {
        this.sourceName = sourceName;
        this.unMuteOnVolumeChange = unMuteOnVolumeChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandObsSetSourceVolume(String sourceName, DialCommandParams dialParams) {
        this(sourceName, false, false, dialParams);
    }

    @Override
    public void execute(DialActionParameters context) {
        var obs = CdiHelper.getBean(OBS.class);
        if (obs.isConnected()) {
            var level = context.dial().getValue(this);
            obs.setSourceVolume(sourceName, level);
            var muted = VolumeMute.of(unMuteOnVolumeChange, muteAtZero).mutedAt(context.dial().getValue(this, 0, 1), context.initial());
            if (muted != null) {
                obs.ensureSourceMute(sourceName, muted);
            }
        }
    }

    @Override
    public String buildLabel() {
        return StringUtils.defaultString(sourceName);
    }
}
