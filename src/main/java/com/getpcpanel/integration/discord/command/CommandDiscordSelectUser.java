package com.getpcpanel.integration.discord.command;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.ButtonFeedbackEvent;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.commands.meta.ControlReference;
import com.getpcpanel.integration.discord.DiscordSelection;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/**
 * Moves a control to the next, previous or first member of your voice channel; the Discord "selected member" actions on
 * that control then act on them. {@code control} -1 is the control the action is on.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("discord.select-user")
@CommandMeta(label = "Discord — select a member", category = CommandCategory.integration, kinds = {CommandKind.button}, integration = "discord", icon = "chevrons-right")
public final class CommandDiscordSelectUser extends CommandDiscord implements DeviceAction {
    @ControlReference
    private final int control;
    @Nullable private final String step;

    @JsonCreator
    public CommandDiscordSelectUser(@JsonProperty("control") @Nullable Integer control, @JsonProperty("step") @Nullable String step) {
        this.control = control == null ? -1 : control;
        this.step = step;
    }

    @Override
    public void execute(DeviceActionParameters context) {
        var target = control >= 0 ? control : TemplateContext.current().control();
        CdiHelper.getBean(DiscordSelection.class).select(context.device(), target, step)
                 .ifPresent(user -> ButtonFeedbackEvent.forCurrentControl(user.displayName(), null).ifPresent(CdiHelper::fire));
    }

    @Override
    public String buildLabel() {
        return switch (StringUtils.defaultIfBlank(step, DiscordSelection.NEXT)) {
            case DiscordSelection.PREVIOUS -> "Previous member — Discord";
            case DiscordSelection.FIRST -> "First member — Discord";
            default -> "Next member — Discord";
        };
    }
}
