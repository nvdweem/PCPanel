package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.ConditionMigration;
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

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.exc.InvalidTypeIdException;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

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

    private final ObjectMapper mapper;
    private final ControlReferences references;
    private final Function<String, String> endpointIdForName;
    private final RunsThings runsThings;

    public SetupImporter(ObjectMapper mapper, ControlReferences references) {
        this(mapper, references, name -> null);
    }

    /** {@code endpointIdForName} finds a connected audio device's id from the name a setup names it by, or gives null. */
    public SetupImporter(ObjectMapper mapper, ControlReferences references, Function<String, String> endpointIdForName) {
        this.mapper = mapper;
        this.references = references;
        this.endpointIdForName = endpointIdForName;
        runsThings = new RunsThings(references, mapper);
    }

    private static final java.util.regex.Pattern COLOR = java.util.regex.Pattern.compile("#[0-9a-fA-F]{6}");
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
     * (another when the library holds a different curve of that id), which the controls and actions then use. It is only
     * called for a setup that can be read.
     */
    public Profile apply(DeviceDescriptor descriptor, String text, String name, boolean confirmed, Supplier<LightingConfig> lighting,
            Function<CurveDefinition, String> addCurve) {
        var profile = new Profile(name, lighting);
        applyTo(profile, descriptor, text, confirmed, addCurve);
        return profile;
    }

    /** As above, into {@code profile}, which has no actions yet. */
    void applyTo(Profile profile, DeviceDescriptor descriptor, String text, boolean confirmed, Function<CurveDefinition, String> addCurve) {
        var parsed = parse(descriptor, text);
        if (!parsed.preview().runs().isEmpty() && !confirmed) {
            throw new SetupException("This setup runs programs or sends requests; confirm them first");
        }
        resolveAudioDevices(parsed.controls());
        fill(new Profile(profile.getName(), profile::getLightingConfig), parsed); // throws for a setup that can't be read, before anything of it is kept
        var curveIds = new HashMap<String, String>();
        for (var curve : parsed.curves()) {
            curveIds.put(curve.id(), addCurve.apply(curve));
        }
        for (var params : parsed.controls().findValues(SetupExporter.DIAL_PARAMS)) {
            if (params instanceof ObjectNode own && curveIds.containsKey(own.path("curve").asString(""))) {
                own.put("curve", curveIds.get(own.get("curve").asString("")));
            }
        }
        fill(profile, parsed);
        profile.getKnobSettings().values().stream().filter(Objects::nonNull).filter(s -> curveIds.containsKey(s.getCurve()))
               .forEach(s -> s.setCurve(curveIds.get(s.getCurve())));
    }

    /** Puts a setup's actions, settings and notifications in {@code profile}. */
    private void fill(Profile profile, Parsed parsed) {
        parsed.controls().properties().forEach(entry -> {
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
            read(control, "settings", KnobSetting.class).ifPresent(s -> profile.getKnobSettings().put(index, SetupIcons.sanitize(s)));
            read(control, "banks", ControlBanks.class).ifPresent(b -> profile.getBanks().put(index, b));
            read(control, "output", OutputSetting.class).ifPresent(o -> profile.getOutputData().put(index, o));
        });
        var notifications = new HashMap<String, List<NotificationAlert>>();
        parsed.notifications().forEach((control, alerts) ->
                notifications.put(control, alerts.stream().map(a -> a.withId(UUID.randomUUID().toString())).toList()));
        profile.setNotifications(notifications);
        ConditionMigration.moveLights(profile); // a setup from before conditions holds a light's template
        if (!profile.getBanks().isEmpty()) {
            profile.setBankOrder(parsed.bankOrder());
            ProfileBanks.normalize(profile);
        }
    }

    /** The bank order a setup carries: at most {@value #MAX_BANKS} names; null when it has none. */
    @Nullable
    private static List<String> bankOrder(JsonNode node) {
        if (!node.isArray()) {
            return null;
        }
        var order = new ArrayList<String>();
        node.forEach(n -> {
            if (n.isString() && StringUtils.isNotBlank(n.asString("")) && order.size() < MAX_BANKS) {
                order.add(StringUtils.left(n.asString("").strip(), 64));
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
        } catch (JacksonException e) {
            throw new SetupException("This isn't a setup: " + e.getOriginalMessage());
        }
        if (!(setup instanceof ObjectNode) || setup.path("formatVersion").asInt(-1) != SetupExporter.FORMAT_VERSION) {
            throw new SetupException("This isn't a setup this version can read");
        }
        var target = setup.path("target").asString("");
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
        controls.propertyNames().forEach(names::add);
        for (var id : names) {
            if (ids.indexOf(id) == null) {
                skipped.add(id);
                controls.remove(id);
            } else {
                applied++;
            }
        }
        references.toIndices(controls, ids::indexOf).forEach(id -> skipped.add("an action naming " + id));
        blankHidden(controls);
        checkTypes(controls);
        controls.properties().forEach(entry -> checkReadable(entry.getValue()));
        var runs = new ArrayList<String>();
        controls.properties().forEach(entry -> collectRuns(entry.getKey(), entry.getValue(), runs));
        var notifications = notifications(descriptor, ids, setup.path("notifications"), skipped);
        var preview = new SetupPreview(tidyName(setup.path("name").asString("")), text(setup, "author"), text(setup, "description"),
                applied, List.copyOf(skipped), List.copyOf(runs), (int) notifications.values().stream().flatMap(List::stream).filter(NotificationAlert::isNotification).count());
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
        byControl.properties().forEach(entry -> {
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
                        requireColor(alert.color());
                        requireColor(alert.blinkColor());
                        alerts.add(alert.withId(null).withTarget(null));
                    }
                } catch (JacksonException | IllegalArgumentException e) {
                    throw new SetupException("This setup's notifications can't be read: " + e.getMessage());
                }
            }
            if (!alerts.isEmpty()) {
                result.put(control, List.copyOf(alerts));
            }
        });
        return result;
    }

    /** A color is {@code #RRGGBB} or absent: the UI shows it as written, where other text could be more than a color. */
    private static void requireColor(@Nullable String color) {
        if (StringUtils.isNotEmpty(color) && !COLOR.matcher(color).matches()) {
            throw new SetupException("This setup has a color that isn't one: " + StringUtils.abbreviate(RunsThings.visible(color), 40));
        }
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
            } catch (JacksonException | IllegalArgumentException e) {
                // not a curve: its controls run straight through
            }
        }
        return result;
    }

    private void checkTypes(JsonNode node) {
        if (node instanceof ObjectNode object && object.has("_type") && !references.isKnownType(object.path("_type").asString(""))) {
            throw new SetupException("This setup uses an action this version doesn't know: " + object.path("_type").asString(""));
        }
        node.forEach(this::checkTypes);
    }

    /** An agent's copy of a setup names what it lacks: that stays empty, the text to type or copy included. */
    private static void blankHidden(JsonNode node) {
        if (node instanceof ObjectNode object && object.has("_type")) {
            var hidden = object.remove(SetupExporter.HIDDEN);
            if (hidden != null && !object.has("text") && hidden.valueStream().anyMatch(name -> "text".equals(name.asString("")))) {
                object.put("text", "");
            }
        }
        node.forEach(SetupImporter::blankHidden);
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field).asString("");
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
        } catch (JacksonException | IllegalArgumentException e) {
            throw new SetupException("This setup can't be read: " + e.getMessage());
        }
    }

    /** A profile name: one line, at most {@value #MAX_NAME} characters. */
    public static String tidyName(String name) {
        var tidy = name.replaceAll("\\p{Cntrl}+", " ").replaceAll("\\s+", " ").strip();
        tidy = tidy.length() > MAX_NAME ? tidy.substring(0, MAX_NAME).strip() : tidy;
        return tidy.isEmpty() ? "Setup" : tidy;
    }

    private void collectRuns(String control, JsonNode node, List<String> runs) {
        if (node instanceof ArrayNode array) {
            array.forEach(element -> collectRuns(control, element, runs));
        } else if (node instanceof ObjectNode object) {
            var runsNow = runsThings.describe(object);
            if (runsNow != null) {
                runs.add(control + ": " + runsNow);
            }
            object.forEach(child -> collectRuns(control, child, runs));
        }
    }

    /** A setup names audio devices by name; on this PC that becomes the id of the connected device of that name. */
    private void resolveAudioDevices(JsonNode node) {
        if (node instanceof ArrayNode array) {
            for (var i = 0; i < array.size(); i++) {
                resolveAudioDevices(array.get(i));
            }
        } else if (node instanceof ObjectNode object) {
            var type = references.typeOf(object.path("_type").asString(""));
            var names = new ArrayList<String>();
            object.propertyNames().forEach(names::add);
            for (var name : names) {
                var value = object.get(name);
                if (type != null && type.getName().contains(".volume.") && !name.endsWith("Name")) {
                    if (value.isString()) {
                        var id = endpointIdForName.apply(value.asString(""));
                        if (id != null) {
                            object.put(name, id);
                        }
                    } else if (value instanceof ArrayNode list) {
                        for (var i = 0; i < list.size(); i++) {
                            var id = list.get(i).isString() ? endpointIdForName.apply(list.get(i).asString("")) : null;
                            if (id != null) {
                                list.set(i, tools.jackson.databind.node.StringNode.valueOf(id));
                            }
                        }
                    }
                }
                resolveAudioDevices(value);
            }
        }
    }
}
