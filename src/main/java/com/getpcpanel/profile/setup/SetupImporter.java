package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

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
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.setup.dto.SetupPreview;

/**
 * Reads a setup someone shared, which may be anything: it must be small, of this format, for this kind of device, and
 * hold only actions this version knows. Controls the device lacks are skipped, and actions that run things on this PC
 * are listed so the person importing confirms them first.
 */
public class SetupImporter {
    static final int MAX_LENGTH = 512 * 1024;
    private static final Set<String> RUNS_THINGS = Set.of("program.run", "program.shortcut", "program.end-program", "keyboard.keystroke",
            "output.http-request", "mqtt.publish", "osc.send", "homeassistant.action", "homeassistant.value");

    private final ObjectMapper mapper;
    private final ControlReferences references;

    public SetupImporter(ObjectMapper mapper, ControlReferences references) {
        this.mapper = mapper;
        this.references = references;
    }

    private record Parsed(SetupPreview preview, ObjectNode controls, ControlIds ids) {
    }

    public SetupPreview preview(DeviceDescriptor descriptor, String text) {
        return parse(descriptor, text).preview();
    }

    /** A new profile named {@code name} holding the setup's actions; the caller adds it to the device and saves. */
    public Profile apply(DeviceDescriptor descriptor, String text, String name, boolean confirmed, Supplier<LightingConfig> lighting) {
        var parsed = parse(descriptor, text);
        if (!parsed.preview().runs().isEmpty() && !confirmed) {
            throw new SetupException("This setup runs programs or sends requests; confirm them first");
        }
        var profile = new Profile(name, lighting);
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
        return profile;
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
        var preview = new SetupPreview(StringUtils.defaultIfBlank(setup.path("name").asText(""), "Setup"), text(setup, "author"), text(setup, "description"),
                applied, List.copyOf(skipped), List.copyOf(runs));
        return new Parsed(preview, controls, ids);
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

    private <T> java.util.Optional<T> read(JsonNode control, String slot, Class<T> type) {
        var node = control.get(slot);
        if (node == null || node.isNull()) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.ofNullable(mapper.treeToValue(node, type));
        } catch (InvalidTypeIdException e) {
            throw new SetupException("This setup uses an action this version doesn't know: " + e.getTypeId());
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new SetupException("This setup can't be read: " + e.getMessage());
        }
    }

    private static void collectRuns(String control, JsonNode node, List<String> runs) {
        if (node instanceof ArrayNode array) {
            array.forEach(element -> collectRuns(control, element, runs));
        } else if (node instanceof ObjectNode object) {
            var type = object.path("_type").asText("");
            if (RUNS_THINGS.contains(type)) {
                runs.add(control + ": " + describe(type, object));
            }
            object.forEach(child -> collectRuns(control, child, runs));
        }
    }

    private static String describe(String type, ObjectNode command) {
        return switch (type) {
            case "program.run" -> "runs " + command.path("command").asText("");
            case "program.shortcut" -> "opens " + command.path("shortcut").asText("");
            case "program.end-program" -> "ends " + command.path("name").asText("a program");
            case "keyboard.keystroke" -> "types keystrokes";
            case "output.http-request" -> "sends a request to " + command.path("url").asText("");
            case "mqtt.publish" -> "publishes to MQTT " + command.path("topic").asText("");
            case "osc.send" -> "sends OSC " + command.path("address").asText("");
            default -> "runs a Home Assistant action";
        };
    }
}
