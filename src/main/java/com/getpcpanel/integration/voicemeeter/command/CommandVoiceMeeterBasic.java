package com.getpcpanel.integration.voicemeeter.command;

import org.apache.commons.lang3.StringUtils;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.integration.voicemeeter.Voicemeeter;

import lombok.Getter;
import lombok.ToString;

@Getter
@ToString(callSuper = true)
@JsonTypeName("com.getpcpanel.commands.command.CommandVoiceMeeterBasic")
@CommandMeta(label = "Voicemeeter — strip or bus", category = CommandCategory.integration, kinds = {CommandKind.dial}, integration = "voicemeeter", icon = "sliders")
public class CommandVoiceMeeterBasic extends CommandVoiceMeeter implements DialAction {
    private final Voicemeeter.ControlType ct;
    private final int index;
    private final Voicemeeter.DialType dt;
    /** The mute switches apply to the gain only. */
    private final boolean unMuteOnVolumeChange;
    private final boolean muteAtZero;
    private final DialCommandParams dialParams;

    @JsonCreator
    public CommandVoiceMeeterBasic(
            @JsonProperty("ct") Voicemeeter.ControlType ct,
            @JsonProperty("index") int index,
            @JsonProperty("dt") Voicemeeter.DialType dt,
            @JsonProperty("unMuteOnVolumeChange") boolean unMuteOnVolumeChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") DialCommandParams dialParams) {
        this.ct = ct;
        this.index = index;
        this.dt = dt;
        this.unMuteOnVolumeChange = unMuteOnVolumeChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandVoiceMeeterBasic(Voicemeeter.ControlType ct, int index, Voicemeeter.DialType dt, DialCommandParams dialParams) {
        this(ct, index, dt, false, false, dialParams);
    }

    @Override
    public void execute(DialActionParameters context) {
        var voiceMeeter = CdiHelper.getBean(Voicemeeter.class);
        if (voiceMeeter.login()) {
            var level = context.dial().getValue(this);
            voiceMeeter.controlLevel(ct, index, dt, level);
            var muted = VolumeMute.of(unMuteOnVolumeChange, muteAtZero).mutedAt(context.dial().getValue(this, 0, 1), context.initial());
            if (muted != null && dt == Voicemeeter.DialType.GAIN) {
                voiceMeeter.setMute(ct, index, muted);
            }
        }
    }

    @Override
    public String buildLabel() {
        var label = ct == null ? null : CdiHelper.getBean(Voicemeeter.class).labelOf(ct, index);
        return StringUtils.isBlank(label) ? ct + " " + (index + 1) : label.strip();
    }
}
