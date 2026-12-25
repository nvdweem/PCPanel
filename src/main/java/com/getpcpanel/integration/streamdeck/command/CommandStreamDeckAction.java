package com.getpcpanel.integration.streamdeck.command;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.ButtonAction;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.streamdeck.StreamDeckService;
import com.getpcpanel.integration.streamdeck.StreamDeckStates;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/** Presses an action on Stream Deck's MCP Deck, so a button can run what a Stream Deck plugin offers. */
@Getter
@ToString(callSuper = true)
@JsonTypeName("streamdeck.action")
@CommandMeta(label = "Stream Deck action", category = CommandCategory.integration, kinds = { CommandKind.button }, integration = "streamdeck", icon = "grid")
public class CommandStreamDeckAction extends Command implements ButtonAction {
    private final String actionId;
    /** What the action was called when it was picked, to name it by while Stream Deck is closed. */
    private final String actionName;

    @JsonCreator
    public CommandStreamDeckAction(@JsonProperty("actionId") String actionId, @JsonProperty("actionName") String actionName) {
        this.actionId = StringUtils.defaultString(actionId);
        this.actionName = StringUtils.defaultString(actionName);
    }

    @Override
    public void execute() {
        if (!actionId.isBlank()) {
            CdiHelper.getBean(StreamDeckService.class).press(actionId, actionName)
                     .thenRun(() -> CdiHelper.getBean(StreamDeckStates.class).refreshSoon());
        }
    }

    @Override
    public String buildLabel() {
        return StringUtils.defaultIfBlank(actionName, "Stream Deck action");
    }
}
