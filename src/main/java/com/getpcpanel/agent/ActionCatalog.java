package com.getpcpanel.agent;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.profile.setup.ControlReferences;
import com.getpcpanel.util.ValueInterpolator;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an agent is told about every action and setting, from {@code agent/fields.json}, and the check of what it sends
 * against that. The UI's own descriptions are Angular code, which the backend can't read. A test holds the file to the
 * actions' real fields.
 *
 * <p>A field's {@code is} says what its value looks like: {@code text}, {@code texts},
 * {@code formula} (one {@link ValueInterpolator} works out), {@code number}, {@code yesNo},
 * {@code option} (one of the keys of {@code options}), {@code color} ({@code #RRGGBB}), {@code actions} (an object of a
 * list {@code commands} and how they run), {@code positions}, {@code control} (a control's id, or -1 for the one the
 * action is on), and for the lights {@code byte}, {@code flag} and nested objects.
 */
public class ActionCatalog {
    static final String FILE = "agent/fields.json";
    static final String TURNING = "dialParams";
    private static final String TYPE = Command.TYPE_PROPERTY;
    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");
    /** With how solid it is, as the overlay reads it. */
    private static final Pattern ALPHA_COLOR = Pattern.compile("#[0-9a-fA-F]{6}(?:[0-9a-fA-F]{2})?|rgba?\\((?:\\s*\\d{1,3}\\s*,){2}\\s*\\d{1,3}\\s*(?:,\\s*(?:0|1|[01]?\\.\\d{1,6})\\s*)?\\)");
    private static final int MAX_TEXT = 10_000;
    private static final int MAX_LIST = 100;
    private static final int MAX_DEPTH = 4;

    private final JsonNode fields;
    private final ControlReferences references;
    /** Every action a user can pick, by its current id. */
    private final Map<String, CommandMeta> actions = new TreeMap<>();

    public ActionCatalog(ObjectMapper mapper, List<Class<? extends Command>> types, ControlReferences references) {
        this.references = references;
        try (var in = Thread.currentThread().getContextClassLoader().getResourceAsStream(FILE)) {
            fields = mapper.readTree(in);
        } catch (IOException | JacksonException e) {
            throw new IllegalStateException("Unable to read " + FILE, e);
        }
        for (var type : types) {
            var meta = type.getAnnotation(CommandMeta.class);
            var name = type.getAnnotation(JsonTypeName.class);
            if (meta != null && name != null) {
                actions.put(name.value(), meta);
            }
        }
    }

    public Map<String, CommandMeta> actions() {
        return actions;
    }

    /** One line about action {@code id}. */
    public String about(String id) {
        return fields.path("actions").path(id).path("about").asString("");
    }

    /** When a light following action {@code id} is on; empty for an action without a state, whose light is on while held. */
    public String lights(String id) {
        return fields.path("actions").path(id).path("lights").asString("");
    }

    /** The fields of action {@code id}, without its {@code _type}. */
    public Map<String, JsonNode> fieldsOf(String id) {
        return fieldMap(fields.path("actions").path(id).path("fields"));
    }

    /** The fields of a group of settings: turning, position, settings, output, lighting, light.knob, ... */
    public Map<String, JsonNode> group(String name) {
        var node = fields;
        for (var part : name.split("\\.")) {
            node = node.path(part);
        }
        return fieldMap(node);
    }

    private static Map<String, JsonNode> fieldMap(JsonNode node) {
        var result = new LinkedHashMap<String, JsonNode>();
        node.properties().forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    /** The current id of the action {@code id} names, under that or an older id; null when there is none to pick. */
    @Nullable
    public String currentId(@Nullable String id) {
        if (id == null) {
            return null;
        }
        var type = references.typeOf(id);
        var name = type == null ? null : type.getAnnotation(JsonTypeName.class);
        return name != null && actions.containsKey(name.value()) ? name.value() : null;
    }

    /**
     * Checks an action an agent made for a slot of {@code kind} and fills in what it left out; throws what is wrong with
     * it. A control it names is still an id afterwards.
     */
    public void complete(JsonNode action, CommandKind kind) {
        complete(action, kind, 0);
    }

    private void complete(JsonNode node, CommandKind kind, int depth) {
        if (!(node instanceof ObjectNode action)) {
            throw new AgentException("An action is an object with a _type and its fields");
        }
        var id = currentId(action.path(TYPE).asString(null));
        if (id == null) {
            throw new AgentException("There is no action '" + action.path(TYPE).asString("") + "'; list_actions gives them");
        }
        if (depth > MAX_DEPTH) {
            throw new AgentException("Actions are nested too deep");
        }
        var kinds = List.of(actions.get(id).kinds());
        if (!kinds.contains(kind)) {
            throw new AgentException(id + (kind == CommandKind.dial ? " only runs on a press, not when turning" : " only runs when turning, not on a press"));
        }
        action.put(TYPE, id);
        var known = fieldsOf(id);
        if (kind == CommandKind.dial) {
            // what every dial action has: how the dial's travel maps to its value
            if (action.path(TURNING) instanceof ObjectNode turning) {
                check(turning, group("turning"), id + "." + TURNING, depth);
                fill(turning, group("turning"));
            } else if (action.hasNonNull(TURNING)) {
                throw new AgentException(id + "." + TURNING + " is an object");
            }
        }
        var names = new ArrayList<String>();
        action.propertyNames().forEach(names::add);
        names.remove(TYPE);
        if (kind == CommandKind.dial) {
            names.remove(TURNING);
        }
        for (var name : names) {
            var field = known.get(name);
            if (field == null) {
                throw new AgentException(id + " has no field '" + name + "'; it has " + (known.isEmpty() ? "none" : String.join(", ", known.keySet())));
            }
            check(action.get(name), field, id + "." + name, depth);
        }
        fill(action, known);
    }

    private static void fill(ObjectNode object, Map<String, JsonNode> known) {
        known.forEach((name, field) -> {
            if (!object.has(name) && field.has("default")) {
                object.set(name, field.get("default").deepCopy());
            }
        });
    }

    /** Checks an object of settings against a {@link #group}, without filling anything in. */
    public void check(JsonNode object, Map<String, JsonNode> known, String where) {
        check(object, known, where, 0);
    }

    private void check(JsonNode object, Map<String, JsonNode> known, String where, int depth) {
        if (!object.isObject()) {
            throw new AgentException(where + " is an object");
        }
        object.properties().forEach(e -> {
            var field = known.get(e.getKey());
            if (field == null) {
                throw new AgentException(where + " has no field '" + e.getKey() + "'; it has " + String.join(", ", known.keySet()));
            }
            check(e.getValue(), field, where + "." + e.getKey(), depth);
        });
    }

    @SuppressWarnings("java:S3776")
    private void check(JsonNode value, JsonNode field, String where, int depth) {
        if (value.isNull()) {
            return;
        }
        switch (field.path("is").asString("")) {
            case "text" -> text(value, where);
            case "formula" -> {
                text(value, where);
                var problem = value.asString("").isBlank() ? null : ValueInterpolator.problem(value.asString(""));
                must(problem == null, where + " doesn't work: " + problem);
            }
            case "texts" -> list(value, where).forEach(v -> text(v, where));
            case "number" -> number(value, field.path("min"), field.path("max"), where);
            case "yesNo", "flag" -> must(value.isBoolean(), where + " is true or false");
            case "option" -> must(value.isString() && field.path("options").has(value.asString("")),
                    where + " is one of " + String.join(", ", fieldMap(field.path("options")).keySet()));
            case "color" -> color(value, where);
            case "colors" -> list(value, where).forEach(v -> color(v, where));
            case "alphaColor" -> must(value.isString() && ALPHA_COLOR.matcher(value.asString("")).matches(), where + " is a color such as #FF8800, or #FF8800CC to see through it a little");
            case "focusRules" -> list(value, where).forEach(rule -> focusRule(rule, where, depth));
            case "byte" -> must(value.isInt() && value.asInt(0) >= 0 && value.asInt(0) <= 255, where + " is a whole number from 0 to 255");
            case "control" -> must(value.isString() || value.isInt() && value.asInt(0) == -1, where + " is a control's id, or -1 for the control the action is on");
            case "actions" -> actions(value, "turn".equals(field.path("slot").asString("")) ? CommandKind.dial : CommandKind.button, where, depth);
            case "positions" -> list(value, where).forEach(v -> {
                check(v, group("position"), where, depth);
                must(v.hasNonNull("start") && v.hasNonNull("end") && v.get("start").asDouble(0) < v.get("end").asDouble(0), where + ": a position starts before it ends");
            });
            case "sensor" -> check(value, group("sensor"), where, depth);
            case "visualizer" -> check(value, group("visualizer"), where, depth);
            case "sources" -> list(value, where).forEach(v -> must(v.isObject() && List.of("OUTPUT", "INPUT", "APP", "ANY_APP").contains(v.path("kind").asString("")),
                    where + ": kind is OUTPUT, INPUT, APP or ANY_APP"));
            default -> throw new IllegalStateException("Unknown kind of field at " + where);
        }
    }

    /** Checks a rule for focus volume: while one of its apps is in front, the actions it has as targets get the level. */
    private void focusRule(JsonNode rule, String where, int depth) {
        must(rule.isObject(), where + ": a rule is an object with sources, targets and includeSource");
        rule.propertyNames().forEach(name -> must(List.of("sources", "targets", "includeSource").contains(name), where + ": a rule has sources, targets and includeSource only"));
        list(rule.path("sources"), where + ".sources").forEach(app -> text(app, where + ".sources"));
        must(!rule.path("sources").isEmpty(), where + ": a rule names at least one app in sources");
        list(rule.path("targets"), where + ".targets").forEach(target -> {
            must(target.isObject() && target.size() == 1 && target.has("command"), where + ".targets: each is {\"command\": an action for turning}");
            complete(target.get("command"), CommandKind.dial, depth + 1);
        });
        must(!rule.has("includeSource") || rule.get("includeSource").isBoolean(), where + ".includeSource is true or false");
    }

    /** Checks a slot's or a nested list of actions: an object of {@code commands} and {@code type}. */
    private void actions(JsonNode value, CommandKind kind, String where, int depth) {
        if (!(value instanceof ObjectNode object)) {
            throw new AgentException(where + " is an object with commands (a list of actions) and type (allAtOnce or sequential)");
        }
        object.propertyNames().forEach(name -> must(List.of("commands", "type").contains(name), where + " has commands and type only"));
        list(object.path("commands"), where + ".commands").forEach(action -> complete(action, kind, depth + 1));
        must(!object.hasNonNull("type") || List.of("allAtOnce", "sequential").contains(object.get("type").asString("")), where + ".type is allAtOnce or sequential");
        if (!object.hasNonNull("type")) {
            object.put("type", "allAtOnce");
        }
    }

    private static JsonNode list(JsonNode value, String where) {
        must(value.isArray(), where + " is a list");
        must(value.size() <= MAX_LIST, where + " has more than " + MAX_LIST + " entries");
        return value;
    }

    private static void text(JsonNode value, String where) {
        must(value.isString(), where + " is text");
        must(value.asString("").length() <= MAX_TEXT, where + " is too long");
    }

    private static void color(JsonNode value, String where) {
        must(value.isString() && (value.asString("").isEmpty() || COLOR.matcher(value.asString("")).matches()), where + " is a color such as #FF8800");
    }

    private static void number(JsonNode value, JsonNode min, JsonNode max, String where) {
        var fits = value.isNumber() && (!min.isNumber() || value.asDouble(0) >= min.asDouble(0)) && (!max.isNumber() || value.asDouble(0) <= max.asDouble(0));
        must(fits, where + " is a number" + (min.isNumber() && max.isNumber() ? " from " + min.asString("") + " to " + max.asString("") : ""));
    }

    private static void must(boolean right, String otherwise) {
        if (!right) {
            throw new AgentException(otherwise);
        }
    }
}
