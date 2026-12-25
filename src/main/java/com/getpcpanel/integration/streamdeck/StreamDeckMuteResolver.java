package com.getpcpanel.integration.streamdeck;

import java.util.Optional;
import java.util.regex.Pattern;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.integration.streamdeck.command.CommandStreamDeckAction;
import com.getpcpanel.integration.volume.mutecolor.MuteStateResolver;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Lets a control's muted color, and the light of a template device's button, follow the state of a Stream Deck action.
 * Following the control's own action goes by Stream Deck's convention, first off and then on; as plugins differ in
 * that, a muted color can also name the action and state it follows ({@link #TARGET}).
 */
@ApplicationScoped
public class StreamDeckMuteResolver implements MuteStateResolver {
    /** {@code StreamDeck: <action id>, <state from 1>}, as the lighting editor writes it. */
    static final Pattern TARGET = Pattern.compile("StreamDeck: (.+), (\\d{1,3})");
    private static final int ON = 1;

    private final StreamDeckStates states;

    @Inject
    public StreamDeckMuteResolver(StreamDeckStates states) {
        this.states = states;
    }

    @Override
    public Optional<Boolean> resolve(Commands command, String target) {
        if (FOLLOW.equals(target)) {
            return command.getCommand(CommandStreamDeckAction.class)
                          .filter(action -> !action.getActionId().isBlank())
                          .flatMap(action -> isIn(action.getActionId(), ON));
        }
        var named = TARGET.matcher(target);
        return named.matches() ? isIn(named.group(1), Integer.parseInt(named.group(2)) - 1) : Optional.empty();
    }

    private Optional<Boolean> isIn(String actionId, int state) {
        return states.stateOf(actionId).map(now -> now == state);
    }
}
