package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.profile.setup.CommandSecrets;
import com.getpcpanel.profile.setup.ControlIds;
import com.getpcpanel.profile.setup.ControlReferences;
import com.getpcpanel.profile.setup.RunsThings;
import com.getpcpanel.profile.setup.SetupExporter;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Turns a slot's actions into what an agent reads and back. As stored they are an object of {@code commands} and
 * {@code type}; an agent gets them with controls by id and without secrets, whose fields it finds named in {@code hidden}.
 */
public class ActionText {
    static final String HIDDEN = SetupExporter.HIDDEN;
    private static final String TYPE = Command.TYPE_PROPERTY;
    /** What a saved action holds besides its fields: values derived from them and an older field nothing shows. */
    private static final List<String> NOT_FIELDS = List.of("invert", "overlayText", "currentIdx");

    private final ObjectMapper mapper;
    private final ControlReferences references;
    private final RunsThings runsThings;

    public ActionText(ObjectMapper mapper, ControlReferences references) {
        this.mapper = mapper;
        this.references = references;
        runsThings = new RunsThings(references, mapper);
    }

    /** The actions as stored, to change and {@link #read} again. */
    public ObjectNode stored(@Nullable Commands commands) {
        return mapper.valueToTree(commands == null ? Commands.EMPTY : commands);
    }

    public Commands read(JsonNode stored) {
        try {
            return mapper.treeToValue(stored, Commands.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new AgentException("PCPanel can't read these actions: " + e.getMessage());
        }
    }

    /** What an agent sees of stored {@code actions}: an action or a slot of them. */
    public JsonNode show(JsonNode actions, ControlIds ids) {
        var copy = actions.deepCopy();
        references.toIds(copy, index -> ids.idOf(index) == null ? "a control this device doesn't have" : ids.idOf(index));
        tidy(copy);
        return copy;
    }

    /** What an agent sees of stored {@code actions} that belong to no device. */
    JsonNode show(JsonNode actions) {
        var copy = actions.deepCopy();
        tidy(copy);
        return copy;
    }

    private void tidy(JsonNode node) {
        if (node instanceof ObjectNode object && object.has(TYPE)) {
            object.remove(NOT_FIELDS);
            var hidden = CommandSecrets.hide(object);
            if (!hidden.isEmpty()) {
                object.set(HIDDEN, mapper.valueToTree(hidden));
            }
        }
        node.forEach(this::tidy);
    }

    /** The fields of a stored {@code action} an agent gets only part of, or that hold an action with such a field. */
    public List<String> partlyHidden(ObjectNode action) {
        var shown = action.deepCopy();
        tidy(shown);
        var result = new ArrayList<String>();
        shown.path(HIDDEN).forEach(name -> {
            if (shown.has(name.asString(""))) {
                result.add(name.asString(""));
            }
        });
        shown.properties().forEach(e -> {
            if (!HIDDEN.equals(e.getKey()) && e.getValue().findValue(HIDDEN) != null) {
                result.add(e.getKey());
            }
        });
        return result;
    }

    /** Writes the controls an agent named in {@code action} as this device's indices. */
    public void resolveControls(ObjectNode action, ControlIds ids) {
        var wrapped = mapper.createArrayNode().add(action);
        var unknown = references.toIndices(wrapped, ids::indexOf);
        if (!unknown.isEmpty()) {
            throw new AgentException("There is no control '" + unknown.getFirst() + "'; get_overview gives the device's controls");
        }
    }

    /**
     * What {@code after} runs on this PC that {@code before} doesn't, in full: every such action that is new, differs in
     * any field, or sits somewhere else among the actions it is nested in. Empty when nothing was added.
     */
    public List<String> addedRuns(JsonNode before, JsonNode after) {
        var known = new HashMap<String, Integer>();
        runs(before, "").forEach(run -> known.merge(run.getKey(), 1, Integer::sum));
        var added = new ArrayList<String>();
        for (var run : runs(after, "")) {
            if (known.merge(run.getKey(), -1, Integer::sum) < 0) {
                added.add(run.getValue());
            }
        }
        return added;
    }

    /** Every action in {@code node} that runs things: what makes it the same one, and what it does. */
    private List<Map.Entry<String, String>> runs(JsonNode node, String inside) {
        var result = new ArrayList<Map.Entry<String, String>>();
        var here = inside;
        if (node instanceof ObjectNode object && object.has(TYPE)) {
            var what = runsThings.describe(object);
            if (what != null) {
                result.add(Map.entry(inside + object, what));
            }
            here = inside + object.path(TYPE).asString("") + ">";
        }
        if (node instanceof ArrayNode) {
            for (var child : node) {
                result.addAll(runs(child, here));
            }
        } else {
            for (var entry : node.properties()) {
                result.addAll(runs(entry.getValue(), here + entry.getKey() + ">"));
            }
        }
        return result;
    }
}
