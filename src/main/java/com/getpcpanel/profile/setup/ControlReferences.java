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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.commands.meta.ControlReference;

/** Translates the {@link ControlReference} fields of serialized commands between this install's indices and control ids. */
public final class ControlReferences {
    private final Map<String, Set<String>> fieldsByType = new HashMap<>();
    private final Set<String> knownTypes = new HashSet<>();

    public ControlReferences(Collection<Class<? extends Command>> commandTypes) {
        for (var type : commandTypes) {
            knownTypes.add(type.getName());
            var meta = type.getAnnotation(CommandMeta.class);
            if (meta != null) {
                knownTypes.addAll(List.of(meta.legacyIds()));
            }
            var name = type.getAnnotation(JsonTypeName.class);
            if (name == null) {
                continue;
            }
            knownTypes.add(name.value());
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                for (var field : c.getDeclaredFields()) {
                    if (field.isAnnotationPresent(ControlReference.class)) {
                        fieldsByType.computeIfAbsent(name.value(), k -> new HashSet<>()).add(field.getName());
                    }
                }
            }
        }
    }

    /** Whether {@code type} names an action this version has. */
    public boolean isKnownType(String type) {
        return knownTypes.contains(type);
    }

    /** Writes every control reference in {@code tree} as the id {@code idOf} gives; -1 and indices without an id stay. */
    public void toIds(JsonNode tree, IntFunction<String> idOf) {
        walk(tree, (command, field) -> {
            var value = command.get(field);
            if (value != null && value.isInt() && value.asInt() >= 0) {
                var id = idOf.apply(value.asInt());
                if (id != null) {
                    command.put(field, id);
                }
            }
            return true;
        });
    }

    /**
     * Writes every control id in {@code tree} as this install's index; an action naming a control {@code indexOf} doesn't
     * know is removed. Returns the ids that were not found.
     */
    public List<String> toIndices(JsonNode tree, Function<String, Integer> indexOf) {
        var unresolved = new ArrayList<String>();
        walk(tree, (command, field) -> {
            var value = command.get(field);
            if (value == null || !value.isTextual()) {
                return true;
            }
            var index = indexOf.apply(value.asText());
            if (index == null) {
                unresolved.add(value.asText());
                return false;
            }
            command.put(field, index.intValue());
            return true;
        });
        return unresolved;
    }

    private interface FieldVisitor {
        /** False removes the command from the list it is in. */
        boolean visit(ObjectNode command, String field);
    }

    private boolean walk(JsonNode node, FieldVisitor visitor) {
        var keep = true;
        if (node instanceof ObjectNode object) {
            var type = object.path("_type").asText(null);
            var fields = type == null ? null : fieldsByType.get(type);
            if (fields != null) {
                for (var field : fields) {
                    keep &= visitor.visit(object, field);
                }
            }
            var names = new ArrayList<String>();
            object.fieldNames().forEachRemaining(names::add);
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
