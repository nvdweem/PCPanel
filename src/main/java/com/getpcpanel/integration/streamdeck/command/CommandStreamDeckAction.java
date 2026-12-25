package com.getpcpanel.integration.streamdeck.command;

import java.util.function.Consumer;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.ButtonFeedbackEvent;
import com.getpcpanel.commands.command.ButtonAction;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.streamdeck.StreamDeckNames;
import com.getpcpanel.integration.streamdeck.StreamDeckService;
import com.getpcpanel.integration.streamdeck.StreamDeckService.Press;
import com.getpcpanel.integration.streamdeck.StreamDeckState;
import com.getpcpanel.integration.streamdeck.StreamDeckStates;
import com.getpcpanel.template.TemplateContext;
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
        if (actionId.isBlank()) {
            return;
        }
        // Stream Deck answers later, on another thread; the overlay still has to know which button this was.
        var scope = TemplateContext.current();
        CdiHelper.getBean(StreamDeckService.class).press(actionId, actionName)
                 .thenAccept(press -> report(press, text -> {
                     var picture = CdiHelper.getBean(StreamDeckService.class).picture(actionId).orElse(null);
                     TemplateContext.run(scope, () -> ButtonFeedbackEvent.forCurrentControl(text, null)
                                                                         .map(event -> event.withIcon(picture)).ifPresent(CdiHelper::fire));
                 }));
    }

    private void report(Press press, Consumer<String> show) {
        if (press.result() != StreamDeckState.ready) {
            show.accept(buildLabel() + " · " + problem(press.result()));
        } else if (press.before().isPresent()) {
            CdiHelper.getBean(StreamDeckStates.class).afterPress(press.before().get(), now -> show.accept(StreamDeckNames.nameAndState(now)));
        } else {
            show.accept(buildLabel());
        }
    }

    private static String problem(StreamDeckState state) {
        return switch (state) {
            case disabled -> "Stream Deck is off in Settings";
            case notInstalled -> "Stream Deck 8.0 or newer is needed";
            case notRunning -> "Stream Deck is not running";
            case deckOff -> "the MCP Deck is off";
            case unavailable, ready -> "not pressed";
        };
    }

    @Override
    public String buildLabel() {
        return StringUtils.defaultIfBlank(actionName, "Stream Deck action");
    }
}
