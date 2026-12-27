package com.getpcpanel.integration.voicemeeter.command;

import org.apache.commons.lang3.StringUtils;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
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
    private final DialCommandParams dialParams;

    @JsonCreator
    public CommandVoiceMeeterBasic(
            @JsonProperty("ct") Voicemeeter.ControlType ct,
            @JsonProperty("index") int index,
            @JsonProperty("dt") Voicemeeter.DialType dt,
            @JsonProperty("dialParams") DialCommandParams dialParams) {
        this.ct = ct;
        this.index = index;
        this.dt = dt;
        this.dialParams = dialParams;
    }

    @Override
    public void execute(DialActionParameters context) {
        var voiceMeeter = CdiHelper.getBean(Voicemeeter.class);
        if (voiceMeeter.login()) {
            voiceMeeter.controlLevel(ct, index, dt, context.dial().getValue(this));
        }
    }

    @Override
    public String buildLabel() {
        var label = ct == null ? null : CdiHelper.getBean(Voicemeeter.class).labelOf(ct, index);
        return StringUtils.isBlank(label) ? ct + " " + (index + 1) : label.strip();
    }
}
