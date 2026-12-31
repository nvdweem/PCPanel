package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.command.Command;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Which actions run things on this PC or beyond it, so someone else's (a setup's, an agent's) are confirmed first. */
public final class RunsThings {
    private static final Pattern LINE_BREAKS = Pattern.compile("[\\s\\p{Z}\\x85]*[\\n\\r\\x0B\\f\\x85\\u2028\\u2029][\\s\\p{Z}\\x85]*");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    /** Control and format characters, and the letters and symbols that show as blank. */
    private static final Pattern UNSEEN = Pattern.compile("[\\p{Cc}\\p{Cf}\\u115F\\u1160\\u2800\\u3164\\uFFA0]");
    /** Those actions, by their current id. */
    static final Set<String> IDS = Set.of("program.run", "program.shortcut", "program.end-program", "keyboard.keystroke",
            "output.http-request", "mqtt.publish", "osc.send", "homeassistant.action", "homeassistant.value", "clipboard.set",
            "obs.action", "discord.join-voice", "discord.screen-share", "discord.toggle-video", "voicemeeter.advanced", "voicemeeter.advanced-button",
            "streamdeck.action");

    private final ControlReferences references;
    private final ObjectMapper mapper;
    private final Map<Class<?>, String> byType = new HashMap<>();

    public RunsThings(ControlReferences references, ObjectMapper mapper) {
        this.references = references;
        this.mapper = mapper;
        IDS.forEach(id -> {
            var type = references.typeOf(id);
            if (type != null) {
                byType.put(type, id);
            }
        });
    }

    /** The current id of {@code command} when it runs things, recognized under an older id too; null when it doesn't. */
    @Nullable
    private String idOf(ObjectNode command) {
        var type = references.typeOf(command.path("_type").asString(""));
        return type == null ? null : byType.get(type);
    }

    /** What {@code command} runs, in full: a part left out could be the part that does the harm. Null when it doesn't run things. */
    @Nullable
    public String describe(ObjectNode written) {
        var id = idOf(written);
        if (id == null) {
            return null;
        }
        var command = asRead(written);
        UnaryOperator<String> field = name -> visible(value(command, name).strip());
        // what is typed or copied keeps its ends, as a line break there presses Enter
        UnaryOperator<String> exact = name -> visible(value(command, name));
        return switch (id) {
            case "program.run" -> "runs " + field.apply("command");
            case "program.shortcut" -> "opens " + field.apply("shortcut")
                                       + (command.path("focusIfRunning").asBoolean(false) ? part(", or brings forward ", field.apply("focusApp")) : "")
                                       + (command.path("leaveIfRunning").asBoolean(false) ? part(", unless this runs: ", StringUtils.firstNonBlank(field.apply("program"), field.apply("focusApp"), "its program")) : "");
            case "program.end-program" -> "ends " + (command.path("specific").asBoolean(false) ? endedBy(command) : "the app you are working in");
            case "keyboard.keystroke" -> "TEXT".equals(command.path("type").asString("")) ? "types " + exact.apply("text") : "presses " + field.apply("keystroke");
            case "output.http-request" -> "sends " + field.apply("method") + " " + field.apply("url") + " " + field.apply("body")
                                          + part(" with headers ", field.apply("headers")) + part(" and reads ", field.apply("readUrl"))
                                          + part(" property ", field.apply("readProperty")) + values(field);
            case "mqtt.publish" -> "publishes " + field.apply("payload") + " to MQTT " + field.apply("topic") + part(" and reads ", field.apply("readTopic"))
                                   + part(" property ", field.apply("readProperty")) + values(field);
            case "osc.send" -> "sends OSC " + field.apply("address") + part(" and reads ", field.apply("readAddress")) + values(field);
            case "clipboard.set" -> "puts on the clipboard: " + exact.apply("text");
            case "obs.action" -> "controls OBS (" + field.apply("action") + ")";
            case "discord.join-voice" -> "joins the Discord voice channel " + field.apply("channelId") + part(" named ", field.apply("channelName"));
            case "discord.screen-share" -> "shares on Discord " + switch (command.path("mode").asString("")) {
                case "FOCUS" -> "the app you are working in";
                case "PROCESS" -> "the app " + firstNamed(command.path("processName"));
                default -> "a screen or app you pick in Discord";
            };
            case "discord.toggle-video" -> "turns your Discord camera on or off";
            case "voicemeeter.advanced-button" -> "changes Voicemeeter " + field.apply("fullParam") + " (" + StringUtils.defaultIfBlank(field.apply("bt"), "TOGGLE") + ")"
                                                  + part(" ", field.apply("stringValue"));
            case "voicemeeter.advanced" -> "sets Voicemeeter " + field.apply("fullParam") + " as the dial turns" + part(", range ", field.apply("ct"));
            case "streamdeck.action" -> "presses " + field.apply("actionId") + part(" named ", field.apply("actionName")) + " on Stream Deck";
            case "homeassistant.value" -> "runs Home Assistant " + field.apply("action") + part(" on server ", field.apply("server"))
                                          + part(" and reads ", field.apply("readEntity")) + part(" attribute ", field.apply("readAttribute")) + values(field);
            default -> "runs Home Assistant " + field.apply("action") + part(" on server ", field.apply("server"));
        };
    }

    /**
     * {@code written} as the action it becomes: a value can be written in more ways than the one it is saved in (a choice
     * by its number, yes as text), and what counts is what the action then holds.
     */
    private ObjectNode asRead(ObjectNode written) {
        try {
            return mapper.valueToTree(mapper.treeToValue(written, Command.class)) instanceof ObjectNode read ? read : unreadable();
        } catch (JacksonException | IllegalArgumentException e) {
            throw new SetupException("An action can't be read: " + e.getMessage());
        }
    }

    private static ObjectNode unreadable() {
        throw new SetupException("An action can't be read");
    }

    /** Every program an End program action names, the one of an older save included. */
    private static String endedBy(ObjectNode command) {
        var apps = new ArrayList<String>();
        command.path("apps").forEach(app -> apps.add(visible(app.asString("").strip())));
        apps.removeIf(String::isEmpty);
        return apps.isEmpty() ? visible(value(command, "name").strip()) : String.join(", ", apps);
    }

    /** The first of {@code names} that isn't blank, which is the one that counts. */
    private static String firstNamed(JsonNode names) {
        for (var name : names) {
            var text = visible(name.asString("").strip());
            if (!text.isEmpty()) {
                return text;
            }
        }
        return "";
    }

    /** How an action that takes a value works it out from the dial's position. */
    private static String values(UnaryOperator<String> field) {
        return part(", value from ", field.apply("min")) + part(", value to ", field.apply("max")) + part(", formula ", field.apply("formula"))
               + part(", per step ", field.apply("stepValue")) + ("true".equals(field.apply("wrap")) ? ", wrapping around" : "");
    }

    /** A field as text, whatever its kind; empty when there is none. */
    private static String value(ObjectNode command, String name) {
        var node = command.path(name);
        return node.isString() || node.isNumber() || node.isBoolean() ? node.asString("") : "";
    }

    /**
     * {@code text} as a person has to read it before agreeing: every character in order with nothing to push the rest out
     * of sight. Runs of blank space become one space, or ⏎ where they break the line, and characters that don't show or
     * reorder the text are written as their code.
     */
    public static String visible(String text) {
        var result = LINE_BREAKS.matcher(text).replaceAll(" ⏎ ");
        result = SPACES.matcher(result).replaceAll(" ");
        return UNSEEN.matcher(result).replaceAll(m -> String.format("⟨U+%04X⟩", m.group().codePointAt(0)));
    }

    private static String part(String before, String text) {
        return text.isEmpty() ? "" : before + text;
    }
}
