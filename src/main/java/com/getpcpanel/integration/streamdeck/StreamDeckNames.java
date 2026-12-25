package com.getpcpanel.integration.streamdeck;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

import dev.niels.streamdeck.StreamDeckAction;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import one.util.streamex.IntStreamEx;
import one.util.streamex.StreamEx;

/** What to call the actions on the MCP Deck and their states. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StreamDeckNames {
    /** The title the user gave the action, else what its plugin calls it. */
    public static String name(StreamDeckAction action) {
        // A title is laid out for a key, so it may span lines.
        return StringUtils.defaultIfBlank(StringUtils.normalizeSpace(action.title()), action.typeName());
    }

    public static String position(StreamDeckAction action) {
        return "row " + (action.row() + 1) + ", key " + (action.column() + 1);
    }

    /** A name for each state; empty for an action with a single one. */
    public static List<String> states(StreamDeckAction action) {
        return action.states().size() < 2 ? List.of()
                : IntStreamEx.ofIndices(action.states()).mapToObj(i -> StringUtils.defaultIfBlank(action.states().get(i), "State " + (i + 1))).toList();
    }

    /** "Toggle Mute · State 2"; just the name for an action with a single state. */
    public static String nameAndState(StreamDeckAction action) {
        var names = states(action);
        var state = action.state();
        return state >= 0 && state < names.size() ? name(action) + " · " + names.get(state) : name(action);
    }

    /** The actions by name; those that share one have their position added. */
    static Map<String, StreamDeckAction> byName(List<StreamDeckAction> actions) {
        var shared = StreamEx.of(actions).map(StreamDeckNames::name).distinct(2).toSet();
        var result = new LinkedHashMap<String, StreamDeckAction>();
        actions.forEach(a -> result.put(shared.contains(name(a)) ? name(a) + " (" + position(a) + ")" : name(a), a));
        return result;
    }
}
