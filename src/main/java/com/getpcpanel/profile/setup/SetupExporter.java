package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Objects;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.setup.dto.SetupExport;
import com.getpcpanel.report.ProfileRedactor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * Writes a profile as a setup others can import. What is personal stays home: credentials (secret-named fields, secret
 * header values, secret URL query values) are removed, Home Assistant servers are left for the importer to pick, Windows
 * audio endpoint ids become the device's name, and Discord members and channels are left out unless asked for. An agent's
 * copy also lacks whatever {@link CommandSecrets} hides from it, each action naming those fields in {@code hidden}.
 */
public class SetupExporter {
    public static final int FORMAT_VERSION = 1;

    /** The field of an action in an agent's copy, naming its fields that lack something. */
    public static final String HIDDEN = "hidden";

    /** The object of a dial action that says how it takes the control's position, its own curve included. */
    static final String DIAL_PARAMS = "dialParams";

    /** Discord values that name nobody in particular. */
    private static final Set<String> DISCORD_SENTINELS = Set.of("", "self", "mic", "output");
    private static final Set<String> DISCORD_PERSONAL = Set.of("username", "target", "userId", "channelId", "channelName", "guildId", "guildName");
    private static final Pattern ENDPOINT_ID = Pattern.compile("\\{0\\.0\\.[01]\\.00000000}\\.\\{[0-9a-fA-F-]{36}}");
    private static final Pattern SECRET_PARAM = Pattern.compile("(?i).*(password|passwd|secret|token|key|auth|sig|signature|session|credential).*");
    /** A web address up to its query: what comes before the path, and the path. */
    private static final Pattern ADDRESS = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*://[^/?#]*)(/[^?#]*)");
    /** A part of a path after which keys follow. */
    private static final Pattern KEY_NAME = Pattern.compile("(?i)(webhooks?|hooks?|keys?|tokens?|secrets?|api[_-]?keys?)");
    /** A part of a path that reads as a generated key: a bot token, a UUID, long hex, or 20 or more mixed letters and digits. */
    private static final Pattern KEY_PART = Pattern.compile("bot\\d+:[\\w-]+|[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}|[0-9a-fA-F]{32,}"
                                                            + "|(?=[\\w-]*[a-z])(?=[\\w-]*[A-Z])(?=[\\w-]*\\d)[\\w-]{20,}");
    private static final Pattern USER_INFO = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*://)[^/@?#]*@");
    /** A JSON string field: group 1 is the name with its colon, group 2 the bare name. */
    private static final Pattern JSON_SECRET = Pattern.compile("(\"([^\"\\\\]+)\"\\s*:\\s*)\"(?:[^\"\\\\]|\\\\.)*\"");
    private static final Pattern SECRET_HEADER = Pattern.compile("(?i)(authorization|proxy-authorization|cookie|.*token.*|.*key.*|.*secret.*|.*auth.*)");

    /**
     * {@code curves} is the user's curve library; the ones the profile's controls and actions use go along. {@code notifications} are the
     * notifications to share, per control as the save names it, top first; empty to share none.
     */
    public record Options(String name, @Nullable String author, @Nullable String description, boolean keepDiscord, List<CurveDefinition> curves,
                          Map<String, List<NotificationAlert>> notifications, boolean hideSecrets) {
        public Options(String name, @Nullable String author, @Nullable String description, boolean keepDiscord, List<CurveDefinition> curves,
                Map<String, List<NotificationAlert>> notifications) {
            this(name, author, description, keepDiscord, curves, notifications, false);
        }

        public Options(String name, @Nullable String author, @Nullable String description, boolean keepDiscord, List<CurveDefinition> curves) {
            this(name, author, description, keepDiscord, curves, Map.of());
        }

        public Options(String name, @Nullable String author, @Nullable String description, boolean keepDiscord) {
            this(name, author, description, keepDiscord, List.of());
        }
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
        var review = new ArrayList<String>();
        var unnamed = references.toIds(controls, ids::idOf);
        if (unnamed > 0) {
            review.add("left out " + unnamed + (unnamed == 1 ? " action" : " actions") + " naming a control this device has no name for");
        }
        var discordNames = new TreeSet<String>();
        controls.properties().forEach(control -> clean(control.getKey(), control.getValue(), options, endpointName, review, discordNames));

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
        var used = Stream.concat(
                profile.getKnobSettings().values().stream().filter(Objects::nonNull).map(KnobSetting::getCurve).filter(Objects::nonNull),
                controls.findValues(DIAL_PARAMS).stream().map(params -> params.path("curve")).filter(JsonNode::isString).map(JsonNode::stringValue)).collect(Collectors.toSet());
        var curves = options.curves().stream().filter(c -> c != null && used.contains(c.id())).toList();
        if (!curves.isEmpty()) {
            setup.set("curves", mapper.valueToTree(curves));
        }
        if (!profile.getBanks().isEmpty()) {
            setup.set("bankOrder", mapper.valueToTree(ProfileBanks.order(profile)));
        }
        var notifications = notifications(ids, options.notifications(), review);
        if (!notifications.isEmpty()) {
            setup.set("notifications", notifications);
        }
        try {
            return new SetupExport(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(setup), List.copyOf(review), List.copyOf(discordNames));
        } catch (Exception e) {
            throw new IllegalStateException("Unable to write the setup", e);
        }
    }

    /**
     * The notifications per control, a template device's controls by their id ({@code control:<id>}), without the ids the
     * save gives them; a window title text is listed for review, as it may name someone.
     */
    private ObjectNode notifications(ControlIds ids, Map<String, List<NotificationAlert>> byControl, List<String> review) {
        var result = mapper.createObjectNode();
        byControl.forEach((control, alerts) -> {
            var key = control;
            if (control.startsWith(NOTIFICATION_CONTROL)) {
                var index = parseIndex(control.substring(NOTIFICATION_CONTROL.length()));
                var id = index == null ? null : ids.idOf(index);
                if (id == null) {
                    return;
                }
                key = NOTIFICATION_CONTROL + id;
            }
            var list = mapper.createArrayNode();
            for (var alert : alerts == null ? List.<NotificationAlert>of() : alerts) {
                if (alert == null) {
                    continue;
                }
                ObjectNode node = mapper.valueToTree(alert.withId(null).withTarget(null));
                var empty = new ArrayList<String>();
                node.properties().forEach(field -> {
                    if (field.getValue().isNull()) {
                        empty.add(field.getKey());
                    }
                });
                node.remove(empty);
                list.add(node);
                if (alert.trigger() == AlertTrigger.WINDOW_TITLE && StringUtils.isNotBlank(alert.pattern())) {
                    review.add(key + ": a notification while a window title contains \"" + alert.pattern() + "\"");
                }
            }
            if (!list.isEmpty()) {
                result.set(key, list);
            }
        });
        return result;
    }

    /** How a notification names a template device's control: {@code control:<index>} in the save, {@code control:<id>} in a setup. */
    static final String NOTIFICATION_CONTROL = "control:";

    @Nullable
    static Integer parseIndex(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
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

    private void clean(String control, JsonNode node, Options options, Function<String, String> endpointName, List<String> review, Set<String> discordNames) {
        if (node instanceof ArrayNode array) {
            for (var i = array.size() - 1; i >= 0; i--) {
                var element = array.get(i);
                if (element.isString() && ENDPOINT_ID.matcher(element.asString("")).find()) {
                    array.set(i, StringNode.valueOf(nameEndpoints(control, element.asString(""), endpointName, review)));
                } else if (element instanceof ObjectNode command && !options.keepDiscord() && namesDiscordMember(command)) {
                    review.add(control + ": left out a Discord action naming a member or channel");
                    array.remove(i);
                } else {
                    clean(control, element, options, endpointName, review, discordNames);
                }
            }
            return;
        }
        if (!(node instanceof ObjectNode object)) {
            return;
        }
        var type = object.path("_type").asString("");
        // before anything reads the action, so the review shows no more of it than the setup does
        var hidden = options.hideSecrets() && object.has("_type") ? CommandSecrets.hide(object) : List.<String>of();
        if ("output.http-request".equals(type)) {
            CommandSecrets.cleanRequest(object);
        }
        reviewCommand(control, type, object, review);
        if (type.toLowerCase(Locale.ROOT).contains("discord")) {
            DISCORD_PERSONAL.forEach(f -> {
                var value = object.path(f).asString("");
                if (!DISCORD_SENTINELS.contains(value)) {
                    discordNames.add(value);
                }
            });
        }
        if (type.startsWith("homeassistant.")) {
            object.remove("server");
        }
        if ("device.show-virtual".equals(type)) { // a virtual device of this PC
            object.remove("device");
        }
        var names = new ArrayList<String>();
        object.propertyNames().forEach(names::add);
        var audio = isAudioCommand(type);
        for (var name : names) {
            var value = object.get(name);
            if (audio && !name.endsWith("Name")) { // a device id of another platform (a PulseAudio sink) as its device's name
                if (value.isString() && !ENDPOINT_ID.matcher(value.asString("")).find() && endpointName.apply(value.asString("")) != null) {
                    object.put(name, endpointName.apply(value.asString("")));
                    continue;
                }
                if (value instanceof ArrayNode list) {
                    for (var i = 0; i < list.size(); i++) {
                        var element = list.get(i);
                        if (element.isString() && !ENDPOINT_ID.matcher(element.asString("")).find() && endpointName.apply(element.asString("")) != null) {
                            list.set(i, StringNode.valueOf(endpointName.apply(element.asString(""))));
                        }
                    }
                }
            }
            if (value.isString() && ProfileRedactor.SECRET_FIELD.matcher(name).matches()) {
                object.remove(name);
            } else if (value.isString() && ENDPOINT_ID.matcher(value.asString("")).find()) {
                object.set(name, StringNode.valueOf(nameEndpoints(control, value.asString(""), endpointName, review)));
            } else {
                clean(control, value, options, endpointName, review, discordNames);
            }
        }
        if (!hidden.isEmpty()) {
            object.set(HIDDEN, mapper.valueToTree(hidden));
        }
    }

    /** Windows audio endpoint ids in {@code text} as their device's name; an id of a device not connected now stays, listed. */
    private static String nameEndpoints(String control, String text, Function<String, String> endpointName, List<String> review) {
        return ENDPOINT_ID.matcher(text).replaceAll(m -> {
            var name = endpointName.apply(m.group());
            if (name == null) {
                review.add(control + ": an audio device that isn't connected now, kept as its id (the importer picks one)");
                return m.group().replace("$", "\\$");
            }
            return name.replace("\\", "\\\\").replace("$", "\\$");
        });
    }

    /** Whether {@code type} is a volume-feature action, whose fields may name audio devices. */
    private boolean isAudioCommand(String type) {
        var clazz = references.typeOf(type);
        return clazz != null && clazz.getName().contains(".volume.");
    }

    private static boolean namesDiscordMember(ObjectNode command) {
        if (!command.path("_type").asString("").toLowerCase(Locale.ROOT).contains("discord")) {
            return false;
        }
        return DISCORD_PERSONAL.stream().anyMatch(f -> !DISCORD_SENTINELS.contains(command.path(f).asString("")));
    }

    private static void reviewCommand(String control, String type, ObjectNode command, List<String> review) {
        switch (type) {
            case "program.run" -> review.add(control + ": runs " + command.path("command").asString(""));
            case "program.shortcut" -> review.add(control + ": opens " + command.path("shortcut").asString(""));
            case "output.http-request" -> review.add(control + ": sends " + command.path("method").asString("") + " " + command.path("url").asString("")
                                                     + excerpt(command.path("body").asString("")));
            case "mqtt.publish" -> review.add(control + ": publishes" + excerpt(command.path("payload").asString("")) + " to MQTT topic " + command.path("topic").asString(""));
            case "homeassistant.action", "homeassistant.value" -> review.add(control + ": runs Home Assistant" + excerpt(command.path("action").asString("")));
            case "keyboard.keystroke" -> review.add(control + ": types" + excerpt(command.path("keystroke").asString("") + " " + command.path("text").asString("")));
            case "osc.send" -> review.add(control + ": sends OSC " + command.path("address").asString(""));
            default -> {
            }
        }
    }

    private static String excerpt(String text) {
        var t = text.strip();
        return t.isEmpty() ? "" : " " + (t.length() > 200 ? t.substring(0, 200) + "…" : t);
    }

    /** A request body with the values of secret-named fields (JSON or form) removed. */
    static String cleanBody(String body) {
        var json = JSON_SECRET.matcher(body).replaceAll(m -> SECRET_PARAM.matcher(m.group(2)).matches() ? m.group(1) + "\"\"" : m.group().replace("\\", "\\\\").replace("$", "\\$"));
        return json.contains("{") || !json.contains("=") ? json : cleanParams(json);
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
        url = cleanPath(USER_INFO.matcher(url).replaceFirst("$1"));
        var query = url.indexOf('?');
        if (query < 0) {
            return url;
        }
        var fragment = url.indexOf('#', query);
        var end = fragment < 0 ? url.length() : fragment;
        return url.substring(0, query + 1) + cleanParams(url.substring(query + 1, end)) + url.substring(end);
    }

    /**
     * A web address with the keys in its path removed: every part after one that names a key (a webhook's id and token, the
     * key of {@code /with/key/…}), and a part that reads as a generated key. A {@code {{ }}} tag stays.
     */
    private static String cleanPath(String url) {
        var address = ADDRESS.matcher(url);
        if (!address.find()) {
            return url;
        }
        var parts = address.group(2).split("/", -1);
        var afterKeyName = false;
        for (var i = 0; i < parts.length; i++) {
            var tag = parts[i].contains("{{");
            if (!tag && (afterKeyName || KEY_PART.matcher(parts[i]).matches())) {
                parts[i] = "";
            }
            afterKeyName |= KEY_NAME.matcher(parts[i]).matches();
        }
        return address.group(1) + String.join("/", parts) + url.substring(address.end());
    }

    private static String cleanParams(String query) {
        var params = query.split("&", -1);
        for (var i = 0; i < params.length; i++) {
            var eq = params[i].indexOf('=');
            var name = eq < 0 ? params[i] : params[i].substring(0, eq);
            if (eq >= 0 && SECRET_PARAM.matcher(name.strip()).matches()) {
                params[i] = name + "=";
            }
        }
        return String.join("&", params);
    }
}
