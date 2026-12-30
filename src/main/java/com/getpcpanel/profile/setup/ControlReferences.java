package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.commands.meta.ControlReference;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Translates the {@link ControlReference} fields of serialized commands between this install's indices and control ids. */
public final class ControlReferences {
    private final Map<Class<?>, Set<String>> fieldsByType = new HashMap<>();
    /** Every id an action is written under (its current one and older ones) → its class. A class name alone is none. */
    private final Map<String, Class<? extends Command>> typeById = new HashMap<>();

    public ControlReferences(Collection<Class<? extends Command>> commandTypes) {
        for (var type : commandTypes) {
            var meta = type.getAnnotation(CommandMeta.class);
            if (meta != null) {
                List.of(meta.legacyIds()).forEach(id -> typeById.put(id, type));
            }
            var name = type.getAnnotation(JsonTypeName.class);
            if (name != null) {
                typeById.put(name.value(), type);
            }
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                for (var field : c.getDeclaredFields()) {
                    if (field.isAnnotationPresent(ControlReference.class)) {
                        fieldsByType.computeIfAbsent(type, k -> new HashSet<>()).add(field.getName());
                    }
                }
            }
        }
    }

    /** Whether {@code type} names an action this version has. */
    public boolean isKnownType(String type) {
        return typeById.containsKey(type);
    }

    /** The action an id names, under its current id or an older one; null for anything else. */
    @javax.annotation.Nullable
    public Class<? extends Command> typeOf(String type) {
        return typeById.get(type);
    }

    /**
     * Writes every control reference in {@code tree} as the id {@code idOf} gives (-1 stays); an action naming a control
     * without an id is removed, since its index means another control elsewhere. Returns how many were removed.
     */
    public int toIds(JsonNode tree, IntFunction<String> idOf) {
        var removed = new int[1];
        walk(tree, (command, field) -> {
            var value = command.get(field);
            if (value != null && value.isInt() && value.asInt(0) >= 0) {
                var id = idOf.apply(value.asInt(0));
                if (id == null) {
                    removed[0]++;
                    return false;
                }
                command.put(field, id);
            }
            return true;
        });
        return removed[0];
    }

    /**
     * Writes every control id in {@code tree} as this install's index; an action naming a control {@code indexOf} doesn't
     * know is removed. Returns the ids that were not found.
     */
    public List<String> toIndices(JsonNode tree, Function<String, Integer> indexOf) {
        var unresolved = new ArrayList<String>();
        walk(tree, (command, field) -> {
            var value = command.get(field);
            if (value == null || !value.isString()) {
                return true;
            }
            var index = indexOf.apply(value.asString(""));
            if (index == null) {
                unresolved.add(value.asString(""));
                return false;
            }
            command.put(field, index.intValue());
            return true;
        });
        return unresolved;
    }

    /** Sets every control reference in {@code tree} to -1, the action's own control: an index means another control elsewhere. */
    public void toDefaults(JsonNode tree) {
        walk(tree, (command, field) -> {
            command.put(field, -1);
            return true;
        });
    }

    private interface FieldVisitor {
        /** False removes the command from the list it is in. */
        boolean visit(ObjectNode command, String field);
    }

    private boolean walk(JsonNode node, FieldVisitor visitor) {
        var keep = true;
        if (node instanceof ObjectNode object) {
            var type = object.path("_type").asString(null);
            var command = type == null ? null : typeById.get(type);
            var fields = command == null ? null : fieldsByType.get(command);
            if (fields != null) {
                for (var field : fields) {
                    keep &= visitor.visit(object, field);
                }
            }
            var names = new ArrayList<String>();
            object.propertyNames().forEach(names::add);
            for (var name : names) {
                walk(object.get(name), visitor);
            }
        } else if (node instanceof ArrayNode array) {
            for (var i = array.size() - 1; i >= 0; i--) {
                if (!walk(array.get(i), visitor)) {
                    array.remove(i);
                }
            }
        }
        return keep;
    }
}
