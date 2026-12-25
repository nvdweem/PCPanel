package com.getpcpanel.integration.streamdeck;

import javax.annotation.Nullable;

import com.getpcpanel.integration.streamdeck.command.CommandStreamDeckAction;
import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import dev.niels.streamdeck.StreamDeckAction;
import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/** {@code {{ streamDeck.… }}}: the actions on Stream Deck's MCP Deck and their state, as {@link StreamDeckStates} last read them. */
@ApplicationScoped
public class StreamDeckTemplateNamespace implements TemplateNamespace {
    @Inject
    StreamDeckStates states;

    @Override
    public String name() {
        return "streamDeck";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(states, scope);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("Stream Deck: the actions on its MCP Deck and their state")
    public static final class Root {
        private final StreamDeckStates states;
        private final TemplateScope scope;

        Root(StreamDeckStates states, TemplateScope scope) {
            this.states = states;
            this.scope = scope;
        }

        @TemplateDoc("Whether it is connected")
        public boolean isConnected() {
            return states.deck().state() == StreamDeckState.ready;
        }

        @TemplateDoc("Actions on the MCP Deck, by name")
        public LazyMap<ActionView> getAction() {
            var actions = StreamDeckNames.byName(states.deck().actions());
            return LazyMap.of(actions, name -> ActionView.of(actions.get(name)));
        }

        /** The action this control presses; by its stored name while it is not on the deck. */
        @TemplateDoc("The action this control presses")
        @Nullable
        public TargetView getTarget() {
            var commands = scope.commands();
            var command = commands == null ? null : commands.getCommand(CommandStreamDeckAction.class).orElse(null);
            if (command == null) {
                return null;
            }
            var view = StreamEx.of(states.deck().actions()).findFirst(a -> a.id().equals(command.getActionId())).map(ActionView::of)
                               .orElseGet(() -> new ActionView(command.getActionName(), null, null));
            return new TargetView(view.name(), view.state() == null ? null : view.state() == command.getOnState() + 1, view.state(), view.stateName());
        }
    }

    @TemplateData
    @RegisterForReflection
    public record ActionView(@TemplateDoc("Name") String name, @TemplateDoc("The state it is in: 1, 2, …") @Nullable Integer state,
                             @TemplateDoc("What its state is called") @Nullable String stateName) {
        static ActionView of(StreamDeckAction action) {
            var names = StreamDeckNames.states(action);
            var known = action.state() >= 0 && action.state() < names.size();
            return new ActionView(StreamDeckNames.name(action), known ? action.state() + 1 : null, known ? names.get(action.state()) : null);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    @TemplateData
    @RegisterForReflection
    public record TargetView(@TemplateDoc("Name") String name, @TemplateDoc("Whether it is in the On state chosen for it") @Nullable Boolean on,
                             @TemplateDoc("The state it is in: 1, 2, …") @Nullable Integer state,
                             @TemplateDoc("What its state is called") @Nullable String stateName) {
        @Override
        public String toString() {
            return name;
        }
    }
}
