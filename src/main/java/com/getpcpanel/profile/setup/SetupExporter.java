package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.setup.dto.SetupExport;
import com.getpcpanel.report.ProfileRedactor;

/**
 * Writes a profile as a setup others can import. What is personal stays home: credentials (secret-named fields, secret
 * header values, secret URL query values) are removed, Home Assistant servers are left for the importer to pick, Windows
 * audio endpoint ids become the device's name, and Discord members and channels are left out unless asked for.
 */
public class SetupExporter {
    public static final int FORMAT_VERSION = 1;

    /** Discord values that name nobody in particular. */
    private static final Set<String> DISCORD_SENTINELS = Set.of("", "self", "mic", "output");
    private static final Set<String> DISCORD_PERSONAL = Set.of("username", "target", "userId", "channelId", "channelName", "guildId", "guildName");
    private static final Pattern ENDPOINT_ID = Pattern.compile("\\{0\\.0\\.[01]\\.00000000}\\.\\{[0-9a-fA-F-]{36}}");
    private static final Pattern SECRET_PARAM = Pattern.compile("(?i).*(password|passwd|secret|token|key|auth|sig|signature|session|credential).*");
    private static final Pattern SECRET_HEADER = Pattern.compile("(?i)(authorization|proxy-authorization|cookie|.*token.*|.*key.*|.*secret.*|.*auth.*)");

    public record Options(String name, @Nullable String author, @Nullable String description, boolean keepDiscord) {
    }

    private final ObjectMapper mapper;
    private final ControlReferences references;

    public SetupExporter(ObjectMapper mapper, ControlReferences references) {
        this.mapper = mapper;
        this.references = references;
    }

    /** {@code endpointName} names a Windows audio endpoint id, or gives null for one it doesn't know. */
    public SetupExport export(DeviceDescriptor descriptor, Profile profile, Options options, Function<String, String> endpointName) {
        var ids = ControlIds.of(descriptor);
        var controls = mapper.createObjectNode();
        put(controls, ids, "dial", profile.getDialData());
        put(controls, ids, "press", profile.getButtonData());
        put(controls, ids, "doublePress", profile.getDblButtonData());
        put(controls, ids, "hold", profile.getHoldButtonData());
        put(controls, ids, "release", profile.getReleaseButtonData());
        put(controls, ids, "settings", profile.getKnobSettings());
        put(controls, ids, "banks", profile.getBanks());
        put(controls, ids, "output", profile.getOutputData());
        references.toIds(controls, ids::idOf);

        var review = new ArrayList<String>();
        var discordNames = new TreeSet<String>();
        controls.fields().forEachRemaining(control -> clean(control.getKey(), control.getValue(), options.keepDiscord(), endpointName, review, discordNames));

        var setup = mapper.createObjectNode();
        setup.put("formatVersion", FORMAT_VERSION);
        setup.put("id", idOf(options.name()));
        setup.put("name", options.name());
        if (StringUtils.isNotBlank(options.author())) {
            setup.put("author", options.author());
        }
        if (StringUtils.isNotBlank(options.description())) {
            setup.put("description", options.description());
        }
        setup.put("target", SetupTarget.of(descriptor));
        setup.set("controls", controls);
        try {
            return new SetupExport(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(setup), List.copyOf(review), List.copyOf(discordNames));
        } catch (Exception e) {
            throw new IllegalStateException("Unable to write the setup", e);
        }
    }

    /** A stable id from a name: lowercase letters and digits joined by dashes. */
    public static String idOf(String name) {
        var id = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return id.isEmpty() ? "setup" : id;
    }

    private void put(ObjectNode controls, ControlIds ids, String slot, Map<Integer, ?> data) {
        data.forEach((index, value) -> {
            var id = ids.idOf(index);
            if (id == null || value == null) {
                return;
            }
            var node = mapper.valueToTree(value);
            if (node instanceof ObjectNode object && object.path("commands") instanceof ArrayNode list && list.isEmpty()) {
                return;
            }
            controls.withObject("/" + id).set(slot, node);
        });
    }

    private void clean(String control, JsonNode node, boolean keepDiscord, Function<String, String> endpointName, List<String> review, Set<String> discordNames) {
        if (node instanceof ArrayNode array) {
            for (var i = array.size() - 1; i >= 0; i--) {
                var element = array.get(i);
                if (element instanceof ObjectNode command && !keepDiscord && namesDiscordMember(command)) {
                    review.add(control + ": left out a Discord action naming a member or channel");
                    array.remove(i);
                } else {
                    clean(control, element, keepDiscord, endpointName, review, discordNames);
                }
            }
            return;
        }
        if (!(node instanceof ObjectNode object)) {
            return;
        }
        var type = object.path("_type").asText("");
        reviewCommand(control, type, object, review);
        if (type.toLowerCase(Locale.ROOT).contains("discord")) {
            DISCORD_PERSONAL.forEach(f -> {
                var value = object.path(f).asText("");
                if (!DISCORD_SENTINELS.contains(value)) {
                    discordNames.add(value);
                }
            });
        }
        if (type.startsWith("homeassistant.")) {
            object.remove("server");
        }
        if ("output.http-request".equals(type)) {
            object.put("headers", cleanHeaders(object.path("headers").asText("")));
            object.put("url", cleanUrl(object.path("url").asText("")));
        }
        var names = new ArrayList<String>();
        object.fieldNames().forEachRemaining(names::add);
        for (var name : names) {
            var value = object.get(name);
            if (value.isTextual() && ProfileRedactor.SECRET_FIELD.matcher(name).matches()) {
                object.remove(name);
            } else if (value.isTextual() && ENDPOINT_ID.matcher(value.asText()).find()) {
                var text = ENDPOINT_ID.matcher(value.asText()).replaceAll(m -> StringUtils.defaultString(endpointName.apply(m.group())).replace("$", "\\$"));
                object.set(name, TextNode.valueOf(text));
            } else {
                clean(control, value, keepDiscord, endpointName, review, discordNames);
            }
        }
    }

    private static boolean namesDiscordMember(ObjectNode command) {
        if (!command.path("_type").asText("").toLowerCase(Locale.ROOT).contains("discord")) {
            return false;
        }
        return DISCORD_PERSONAL.stream().anyMatch(f -> !DISCORD_SENTINELS.contains(command.path(f).asText("")));
    }

    private static void reviewCommand(String control, String type, ObjectNode command, List<String> review) {
        switch (type) {
            case "program.run" -> review.add(control + ": runs " + command.path("command").asText(""));
            case "program.shortcut" -> review.add(control + ": opens " + command.path("shortcut").asText(""));
            case "output.http-request" -> review.add(control + ": sends a request to " + host(command.path("url").asText("")));
            case "mqtt.publish" -> review.add(control + ": publishes to MQTT topic " + command.path("topic").asText(""));
            case "osc.send" -> review.add(control + ": sends OSC " + command.path("address").asText(""));
            default -> {
            }
        }
    }

    private static String host(String url) {
        try {
            var host = java.net.URI.create(url.trim()).getHost();
            return host == null ? url : host;
        } catch (IllegalArgumentException e) {
            return url;
        }
    }

    static String cleanHeaders(String headers) {
        var lines = headers.split("\\R", -1);
        for (var i = 0; i < lines.length; i++) {
            var colon = lines[i].indexOf(':');
            if (colon > 0 && SECRET_HEADER.matcher(lines[i].substring(0, colon).trim()).matches()) {
                lines[i] = lines[i].substring(0, colon + 1);
            }
        }
        return String.join("\n", lines);
    }

    static String cleanUrl(String url) {
        var query = url.indexOf('?');
        if (query < 0) {
            return url;
        }
        var fragment = url.indexOf('#', query);
        var end = fragment < 0 ? url.length() : fragment;
        var params = url.substring(query + 1, end).split("&", -1);
        for (var i = 0; i < params.length; i++) {
            var eq = params[i].indexOf('=');
            var name = eq < 0 ? params[i] : params[i].substring(0, eq);
            if (eq >= 0 && SECRET_PARAM.matcher(name).matches()) {
                params[i] = name + "=";
            }
        }
        return url.substring(0, query + 1) + String.join("&", params) + url.substring(end);
    }
}
