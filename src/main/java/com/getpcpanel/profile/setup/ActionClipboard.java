package com.getpcpanel.profile.setup;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The actions last copied, for every window of the UI. PCPanel's own, in memory, and apart from the system's clipboard: an
 * action can hold a password. They are a copy, so they can be pasted after the originals were changed or deleted.
 */
class ActionClipboard {
    private final ObjectMapper mapper;
    private final ControlReferences references;
    @Nullable private Copied copied;

    private record Copied(String serial, JsonNode actions) {
    }

    ActionClipboard(ObjectMapper mapper, ControlReferences references) {
        this.mapper = mapper;
        this.references = references;
    }

    synchronized void copy(String serial, Commands actions) {
        copied = new Copied(serial, mapper.valueToTree(actions));
    }

    /** The copied actions as device {@code serial} can have them, none when nothing was copied; a control they name stays only on its own device. */
    synchronized Commands read(String serial) {
        if (copied == null) {
            return new Commands(List.of(), CommandsType.allAtOnce);
        }
        var actions = copied.actions().deepCopy();
        if (!copied.serial().equals(serial)) {
            references.toDefaults(actions);
        }
        return mapper.treeToValue(actions, Commands.class);
    }
}
