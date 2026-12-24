package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidTypeIdException;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.setup.dto.SetupPreview;

/**
 * Reads a setup someone shared, which may be anything: it must be small, of this format, for this kind of device, and
 * hold only actions this version knows. Controls the device lacks are skipped, and actions that run things on this PC
 * are listed so the person importing confirms them first.
 */
public class SetupImporter {
    static final int MAX_LENGTH = 512 * 1024;
    static final int MAX_CURVES = 32;
    static final int MAX_CURVE_POINTS = 64;
    static final int MAX_NAME = 64;
    static final int MAX_NOTIFICATIONS = 32;
    /** How a PCPanel's light is named in its notifications. */
    private static final Pattern PANEL_LIGHT = Pattern.compile("(knob|slider):\\d{1,2}|logo");
    /** Actions that run things on this PC or beyond it, by their current id. */
    static final Set<String> RUNS_THINGS = Set.of("program.run", "program.shortcut", "program.end-program", "keyboard.keystroke",
            "output.http-request", "mqtt.publish", "osc.send", "homeassistant.action", "homeassistant.value", "clipboard.set",
            "obs.action", "discord.join-voice", "voicemeeter.advanced-button");

    private final ObjectMapper mapper;
    private final ControlReferences references;
    private final Function<String, String> endpointIdForName;
    private final Map<Class<?>, String> runsThings = new HashMap<>();

    public SetupImporter(ObjectMapper mapper, ControlReferences references) {
        this(mapper, references, name -> null);
    }

    /** {@code endpointIdForName} finds a connected audio device's id from the name a setup names it by, or gives null. */
    public SetupImporter(ObjectMapper mapper, ControlReferences references, Function<String, String> endpointIdForName) {
        this.mapper = mapper;
        this.references = references;
        this.endpointIdForName = endpointIdForName;
        RUNS_THINGS.forEach(id -> {
            var type = references.typeOf(id);
            if (type != null) {
                runsThings.put(type, id);
            }
        });
    }

    private static final int MAX_BANKS = 64;

    private record Parsed(SetupPreview preview, ObjectNode controls, ControlIds ids, List<CurveDefinition> curves,
                          Map<String, List<NotificationAlert>> notifications, @Nullable List<String> bankOrder) {
    }

    public SetupPreview preview(DeviceDescriptor descriptor, String text) {
        return parse(descriptor, text).preview();
    }

    /** A new profile named {@code name} holding the setup's actions; the caller adds it to the device and saves. */
    public Profile apply(DeviceDescriptor descriptor, String text, String name, boolean confirmed, Supplier<LightingConfig> lighting) {
        return apply(descriptor, text, name, confirmed, lighting, CurveDefinition::id);
    }

    /**
     * As above; {@code addCurve} adds a curve the setup carries to the user's library and answers the id it got there
     * (another when the library holds a different curve of that id), which the controls then use.
     */
    public Profile apply(DeviceDescriptor descriptor, String text, String name, boolean confirmed, Supplier<LightingConfig> lighting,
            Function<CurveDefinition, String> addCurve) {
        var parsed = parse(descriptor, text);
        if (!parsed.preview().runs().isEmpty() && !confirmed) {
            throw new SetupException("This setup runs programs or sends requests; confirm them first");
        }
        var profile = new Profile(name, lighting);
        resolveAudioDevices(parsed.controls());
        parsed.controls().fields().forEachRemaining(entry -> {
            var index = parsed.ids().indexOf(entry.getKey());
            if (index == null) {
                return;
            }
            var control = entry.getValue();
            read(control, "dial", Commands.class).ifPresent(c -> profile.getDialData().put(index, c));
            read(control, "press", Commands.class).ifPresent(c -> profile.getButtonData().put(index, c));
            read(control, "doublePress", Commands.class).ifPresent(c -> profile.getDblButtonData().put(index, c));
            read(control, "hold", Commands.class).ifPresent(c -> profile.getHoldButtonData().put(index, c));
            read(control, "release", Commands.class).ifPresent(c -> profile.getReleaseButtonData().put(index, c));
            read(control, "settings", KnobSetting.class).ifPresent(s -> profile.getKnobSettings().put(index, s));
            read(control, "banks", ControlBanks.class).ifPresent(b -> profile.getBanks().put(index, b));
            read(control, "output", OutputSetting.class).ifPresent(o -> profile.getOutputData().put(index, o));
        });
        var notifications = new HashMap<String, List<NotificationAlert>>();
        parsed.notifications().forEach((control, alerts) ->
                notifications.put(control, alerts.stream().map(a -> a.withId(UUID.randomUUID().toString())).toList()));
        profile.setNotifications(notifications);
        if (!profile.getBanks().isEmpty()) {
            profile.setBankOrder(parsed.bankOrder());
            ProfileBanks.normalize(profile);
        }
        var curveIds = new HashMap<String, String>();
        for (var curve : parsed.curves()) {
            curveIds.put(curve.id(), addCurve.apply(curve));
        }
        profile.getKnobSettings().values().stream().filter(Objects::nonNull).filter(s -> curveIds.containsKey(s.getCurve()))
               .forEach(s -> s.setCurve(curveIds.get(s.getCurve())));
        return profile;
    }

    /** The bank order a setup carries: at most {@value #MAX_BANKS} names; null when it has none. */
    @Nullable
    private static List<String> bankOrder(JsonNode node) {
        if (!node.isArray()) {
            return null;
        }
        var order = new ArrayList<String>();
        node.forEach(n -> {
            if (n.isTextual() && StringUtils.isNotBlank(n.asText()) && order.size() < MAX_BANKS) {
                order.add(StringUtils.left(n.asText().strip(), 64));
            }
        });
        return order;
    }

    private Parsed parse(DeviceDescriptor descriptor, String text) {
        if (text == null || text.length() > MAX_LENGTH) {
            throw new SetupException("This setup is too large");
        }
        JsonNode setup;
        try {
            setup = mapper.readTree(text);
        } catch (JsonProcessingException e) {
            throw new SetupException("This isn't a setup: " + e.getOriginalMessage());
        }
        if (!(setup instanceof ObjectNode) || setup.path("formatVersion").asInt(-1) != SetupExporter.FORMAT_VERSION) {
            throw new SetupException("This isn't a setup this version can read");
        }
        var target = setup.path("target").asText("");
        var expected = SetupTarget.of(descriptor);
        if (!expected.equals(target)) {
            throw new SetupException("This setup is for " + target + ", not " + expected);
        }
        if (!(setup.path("controls") instanceof ObjectNode controls)) {
            throw new SetupException("This setup has no controls");
        }
        var ids = ControlIds.of(descriptor);
        var skipped = new ArrayList<String>();
        var applied = 0;
        var names = new ArrayList<String>();
        controls.fieldNames().forEachRemaining(names::add);
        for (var id : names) {
            if (ids.indexOf(id) == null) {
                skipped.add(id);
                controls.remove(id);
            } else {
                applied++;
            }
        }
        references.toIndices(controls, ids::indexOf).forEach(id -> skipped.add("an action naming " + id));
        checkTypes(controls);
        controls.fields().forEachRemaining(entry -> checkReadable(entry.getValue()));
        var runs = new ArrayList<String>();
        controls.fields().forEachRemaining(entry -> collectRuns(entry.getKey(), entry.getValue(), runs));
        var notifications = notifications(descriptor, ids, setup.path("notifications"), skipped);
        var preview = new SetupPreview(tidyName(setup.path("name").asText("")), text(setup, "author"), text(setup, "description"),
                applied, List.copyOf(skipped), List.copyOf(runs), notifications.values().stream().mapToInt(List::size).sum());
        return new Parsed(preview, controls, ids, curves(setup.path("curves")), notifications, bankOrder(setup.path("bankOrder")));
    }

    /**
     * The notifications a setup carries, per control as the save names it: a template device's {@code control:<id>} becomes
     * {@code control:<index>}, a PCPanel's light keeps its name. At most {@value #MAX_NOTIFICATIONS} per control, each
     * without an id or target; a control the device lacks is skipped.
     */
    private Map<String, List<NotificationAlert>> notifications(DeviceDescriptor descriptor, ControlIds ids, JsonNode node, List<String> skipped) {
        var result = new LinkedHashMap<String, List<NotificationAlert>>();
        if (!(node instanceof ObjectNode byControl)) {
            return result;
        }
        byControl.fields().forEachRemaining(entry -> {
            var key = entry.getKey();
            String control;
            if (key.startsWith(SetupExporter.NOTIFICATION_CONTROL)) {
                var index = ids.indexOf(key.substring(SetupExporter.NOTIFICATION_CONTROL.length()));
                control = index == null || descriptor.layout() == null ? null : SetupExporter.NOTIFICATION_CONTROL + index;
            } else {
                control = descriptor.layout() == null && PANEL_LIGHT.matcher(key).matches() ? key : null;
            }
            if (control == null) {
                skipped.add("the notifications of " + key);
                return;
            }
            if (!(entry.getValue() instanceof ArrayNode list)) {
                return;
            }
            var alerts = new ArrayList<NotificationAlert>();
            for (var element : list) {
                if (alerts.size() >= MAX_NOTIFICATIONS) {
                    break;
                }
                try {
                    var alert = mapper.treeToValue(element, NotificationAlert.class);
                    if (alert != null && alert.trigger() != null) {
                        alerts.add(alert.withId(null).withTarget(null));
                    }
                } catch (JsonProcessingException | IllegalArgumentException e) {
                    throw new SetupException("This setup's notifications can't be read: " + e.getMessage());
                }
            }
            if (!alerts.isEmpty()) {
                result.put(control, List.copyOf(alerts));
            }
        });
        return result;
    }

    /** The response curves a setup carries: at most {@value #MAX_CURVES}, each with an id and at most {@value #MAX_CURVE_POINTS} points. */
    private List<CurveDefinition> curves(JsonNode node) {
        var result = new ArrayList<CurveDefinition>();
        if (!node.isArray()) {
            return result;
        }
        for (var entry : node) {
            if (result.size() >= MAX_CURVES) {
                break;
            }
            try {
                var curve = mapper.treeToValue(entry, CurveDefinition.class);
                if (curve != null && StringUtils.isNotBlank(curve.id()) && curve.id().length() <= 64
                        && (curve.points() == null || curve.points().size() <= MAX_CURVE_POINTS)) {
                    result.add(curve);
                }
            } catch (JsonProcessingException | IllegalArgumentException e) {
                // not a curve: its controls run straight through
            }
        }
        return result;
    }

    private void checkTypes(JsonNode node) {
        if (node instanceof ObjectNode object && object.has("_type") && !references.isKnownType(object.path("_type").asText(""))) {
            throw new SetupException("This setup uses an action this version doesn't know: " + object.path("_type").asText(""));
        }
        node.forEach(this::checkTypes);
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field).asText("");
        return value.isBlank() ? null : value;
    }

    private void checkReadable(JsonNode control) {
        for (var slot : List.of("dial", "press", "doublePress", "hold", "release")) {
            read(control, slot, Commands.class);
        }
        read(control, "settings", KnobSetting.class);
        read(control, "banks", ControlBanks.class);
        read(control, "output", OutputSetting.class);
    }

    private <T> Optional<T> read(JsonNode control, String slot, Class<T> type) {
        var node = control.get(slot);
        if (node == null || node.isNull()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(mapper.treeToValue(node, type));
        } catch (InvalidTypeIdException e) {
            throw new SetupException("This setup uses an action this version doesn't know: " + e.getTypeId());
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new SetupException("This setup can't be read: " + e.getMessage());
        }
    }

    /** A profile name: one line, at most {@value #MAX_NAME} characters. */
    static String tidyName(String name) {
        var tidy = name.replaceAll("\\p{Cntrl}+", " ").replaceAll("\\s+", " ").strip();
        tidy = tidy.length() > MAX_NAME ? tidy.substring(0, MAX_NAME).strip() : tidy;
        return tidy.isEmpty() ? "Setup" : tidy;
    }

    private void collectRuns(String control, JsonNode node, List<String> runs) {
        if (node instanceof ArrayNode array) {
            array.forEach(element -> collectRuns(control, element, runs));
        } else if (node instanceof ObjectNode object) {
            var type = references.typeOf(object.path("_type").asText(""));
            var id = type == null ? null : runsThings.get(type);
            if (id != null) {
                runs.add(control + ": " + describe(id, object));
            }
            object.forEach(child -> collectRuns(control, child, runs));
        }
    }

    private static String describe(String type, ObjectNode command) {
        return switch (type) {
            case "program.run" -> "runs " + field(command, "command");
            case "program.shortcut" -> "opens " + field(command, "shortcut");
            case "program.end-program" -> "ends " + field(command, "name");
            case "keyboard.keystroke" -> "types " + field(command, "keystroke") + " " + field(command, "text");
            case "output.http-request" -> "sends " + field(command, "method") + " " + field(command, "url") + " " + field(command, "body");
            case "mqtt.publish" -> "publishes " + field(command, "payload") + " to MQTT " + field(command, "topic");
            case "osc.send" -> "sends OSC " + field(command, "address");
            case "clipboard.set" -> "puts on the clipboard: " + field(command, "text");
            case "obs.action" -> "controls OBS (" + field(command, "action") + ")";
            case "discord.join-voice" -> "joins a Discord voice channel " + field(command, "channelName");
            case "voicemeeter.advanced-button" -> "changes Voicemeeter " + field(command, "fullParam") + " " + field(command, "stringValue");
            default -> "runs Home Assistant " + field(command, "action");
        };
    }

    private static String field(ObjectNode command, String name) {
        var value = command.path(name).asText("").strip();
        return value.length() > 200 ? value.substring(0, 200) + "…" : value;
    }

    /** A setup names audio devices by name; on this PC that becomes the id of the connected device of that name. */
    private void resolveAudioDevices(JsonNode node) {
        if (node instanceof ArrayNode array) {
            for (var i = 0; i < array.size(); i++) {
                resolveAudioDevices(array.get(i));
            }
        } else if (node instanceof ObjectNode object) {
            var type = references.typeOf(object.path("_type").asText(""));
            var names = new ArrayList<String>();
            object.fieldNames().forEachRemaining(names::add);
            for (var name : names) {
                var value = object.get(name);
                if (type != null && type.getName().contains(".volume.") && !name.endsWith("Name")) {
                    if (value.isTextual()) {
                        var id = endpointIdForName.apply(value.asText());
                        if (id != null) {
                            object.put(name, id);
                        }
                    } else if (value instanceof ArrayNode list) {
                        for (var i = 0; i < list.size(); i++) {
                            var id = list.get(i).isTextual() ? endpointIdForName.apply(list.get(i).asText()) : null;
                            if (id != null) {
                                list.set(i, com.fasterxml.jackson.databind.node.TextNode.valueOf(id));
                            }
                        }
                    }
                }
                resolveAudioDevices(value);
            }
        }
    }
}
