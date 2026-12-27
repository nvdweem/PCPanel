package com.getpcpanel.profile.setup;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import tools.jackson.databind.node.ObjectNode;

/** Which actions run things on this PC or beyond it, so someone else's (a setup's, an agent's) are confirmed first. */
public final class RunsThings {
    private static final int EXCERPT = 200;
    /** Those actions, by their current id. */
    static final Set<String> IDS = Set.of("program.run", "program.shortcut", "program.end-program", "keyboard.keystroke",
            "output.http-request", "mqtt.publish", "osc.send", "homeassistant.action", "homeassistant.value", "clipboard.set",
            "obs.action", "discord.join-voice", "voicemeeter.advanced-button", "streamdeck.action");

    private final ControlReferences references;
    private final Map<Class<?>, String> byType = new HashMap<>();

    public RunsThings(ControlReferences references) {
        this.references = references;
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

    /** What {@code command} runs, long values cut short; null when it doesn't run things. */
    @Nullable
    public String describe(ObjectNode command) {
        return describe(command, text -> text.length() > EXCERPT ? text.substring(0, EXCERPT) + "…" : text);
    }

    /** What {@code command} runs, in full; null when it doesn't run things. */
    @Nullable
    public String describeInFull(ObjectNode command) {
        return describe(command, UnaryOperator.identity());
    }

    @Nullable
    private String describe(ObjectNode command, UnaryOperator<String> shorten) {
        var id = idOf(command);
        if (id == null) {
            return null;
        }
        UnaryOperator<String> field = name -> shorten.apply(command.path(name).asString("").strip());
        return switch (id) {
            case "program.run" -> "runs " + field.apply("command");
            case "program.shortcut" -> "opens " + field.apply("shortcut");
            case "program.end-program" -> "ends " + (command.path("specific").asBoolean(false) ? field.apply("name") : "the app you are working in");
            case "keyboard.keystroke" -> "TEXT".equals(command.path("type").asString("")) ? "types " + field.apply("text") : "presses " + field.apply("keystroke");
            case "output.http-request" -> "sends " + field.apply("method") + " " + field.apply("url") + " " + field.apply("body")
                                          + part(" with headers ", field.apply("headers")) + part(" and reads ", field.apply("readUrl"));
            case "mqtt.publish" -> "publishes " + field.apply("payload") + " to MQTT " + field.apply("topic");
            case "osc.send" -> "sends OSC " + field.apply("address");
            case "clipboard.set" -> "puts on the clipboard: " + field.apply("text");
            case "obs.action" -> "controls OBS (" + field.apply("action") + ")";
            case "discord.join-voice" -> "joins a Discord voice channel " + field.apply("channelName");
            case "voicemeeter.advanced-button" -> "changes Voicemeeter " + field.apply("fullParam") + " " + field.apply("stringValue");
            case "streamdeck.action" -> "presses " + StringUtils.defaultIfBlank(field.apply("actionName"), field.apply("actionId")) + " on Stream Deck";
            default -> "runs Home Assistant " + field.apply("action");
        };
    }

    private static String part(String before, String text) {
        return text.isEmpty() ? "" : before + text;
    }
}
