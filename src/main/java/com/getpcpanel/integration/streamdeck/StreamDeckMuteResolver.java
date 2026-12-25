package com.getpcpanel.integration.streamdeck;

import java.util.Optional;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.integration.streamdeck.command.CommandStreamDeckAction;
import com.getpcpanel.integration.volume.mutecolor.MuteStateResolver;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Lets a control's muted color, and the light of a template device's button, follow the state of its Stream Deck
 * action: "muted" is the state the action's {@code onState} names, whatever the action does.
 */
@ApplicationScoped
public class StreamDeckMuteResolver implements MuteStateResolver {
    private final StreamDeckStates states;

    @Inject
    public StreamDeckMuteResolver(StreamDeckStates states) {
        this.states = states;
    }

    @Override
    public Optional<Boolean> resolve(Commands command, String target) {
        if (!FOLLOW.equals(target)) {
            return Optional.empty();
        }
        return command.getCommand(CommandStreamDeckAction.class)
                      .filter(action -> !action.getActionId().isBlank())
                      .flatMap(action -> states.stateOf(action.getActionId()).map(state -> state == action.getOnState()));
    }
}
