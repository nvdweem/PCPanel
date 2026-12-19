package com.getpcpanel.integration.discord.command;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.command.StateReadable;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.commands.meta.ControlReference;
import com.getpcpanel.integration.discord.DiscordSelection;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import dev.niels.discord.model.DiscordVoiceUser;
import lombok.Getter;
import lombok.ToString;

/**
 * Mutes, for you, the voice channel member a control has selected; lit while they are muted. {@code control} -1 is the
 * control the action is on.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("discord.selected-user-mute")
@CommandMeta(label = "Discord — mute the selected member", category = CommandCategory.integration, kinds = {CommandKind.button}, integration = "discord", icon = "volume-x")
public final class CommandDiscordSelectedUserMute extends CommandDiscord implements DeviceAction, StateReadable {
    @ControlReference
    private final int control;
    private final MuteType muteType;

    @JsonCreator
    public CommandDiscordSelectedUserMute(@JsonProperty("control") @Nullable Integer control, @JsonProperty("muteType") @Nullable MuteType muteType) {
        this.control = control == null ? -1 : control;
        this.muteType = muteType == null ? MuteType.toggle : muteType;
    }

    private int target(int own) {
        return control >= 0 ? control : own;
    }

    @Override
    public void execute(DeviceActionParameters context) {
        var service = getDiscordService();
        if (!service.isAuthenticated()) {
            return;
        }
        CdiHelper.getBean(DiscordSelection.class).selected(context.device(), target(TemplateContext.current().control()))
                 .ifPresent(user -> service.toggleUserMute(user.username(), muteType));
    }

    @Nullable
    @Override
    public Boolean readState(String serial, int control) {
        return CdiHelper.getBean(DiscordSelection.class).selected(serial, target(control)).map(DiscordVoiceUser::mute).orElse(null);
    }

    @Override
    public String buildLabel() {
        return "Mute selected member — Discord";
    }
}
