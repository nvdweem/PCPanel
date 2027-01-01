package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.VirtualDevices;
import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.alerts.AlertResource;
import com.getpcpanel.alerts.AlertResource.ControlNotificationsDto;
import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.alerts.ConditionStates;
import com.getpcpanel.alerts.ConditionText;
import com.getpcpanel.alerts.ControlConditions;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.NotificationShow;
import com.getpcpanel.template.TemplateInspector;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TemplateService;
import com.getpcpanel.template.rest.dto.TemplateProblemDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A control's list of conditions and notifications as an agent reads and changes it: one line for each thing to show, the
 * top line that is so first. A line is a {@link NotificationAlert} with only the fields {@code agent/fields.json}
 * describes under {@code condition}.
 */
@ApplicationScoped
public class AgentConditions {
    private static final String LINE = "condition";
    private static final String TEXT = "text";
    private static final String ICON = "icon";
    private static final String LEVEL = "level";
    private static final String AUDIO_SOURCE = "audioSource";
    private static final int MAX_LINES = 50;

    @Inject ObjectMapper mapper;
    @Inject AlertResource alerts;
    @Inject ConditionStates states;
    @Inject TemplateInspector inspector;
    @Inject TemplateService templates;
    @Inject AgentDoor door;

    /** The name {@code control}'s list is kept under. */
    private static String key(Place place, String control) {
        if (place.descriptor().layout() != null) {
            return AlertService.TEMPLATE_CONTROL + place.control(control);
        }
        var keys = AgentLighting.conditionKeys(place);
        var key = keys.get(control);
        must(key != null, keys.isEmpty() ? "This device has no lights to show a condition with"
                : "Conditions are for a light by its name: " + String.join(", ", keys.keySet()));
        return key;
    }

    /** Puts the lists of {@code control}, a control's id or a light's name, in {@code target}; nothing for one without. */
    void show(ActionCatalog catalog, Place place, String control, ObjectNode target) {
        if (place.descriptor().layout() == null && !AgentLighting.conditionKeys(place).containsKey(control)) {
            return;
        }
        var key = key(place, control);
        put(catalog, target, "conditions", place.profile().notificationsOf(key));
        put(catalog, target, "conditionsOnEveryProfile", place.device().notificationsOf(key));
        var show = place.device().getNotificationShow() == null ? null : place.device().getNotificationShow().get(key);
        if (show != null && !show.isDefault()) {
            target.set("conditionsShow", mapper.valueToTree(show));
        }
    }

    private void put(ActionCatalog catalog, ObjectNode target, String name, List<NotificationAlert> lines) {
        if (!lines.isEmpty()) {
            var list = target.putArray(name);
            lines.forEach(line -> list.add(shown(catalog, line)));
        }
    }

    private ObjectNode shown(ActionCatalog catalog, NotificationAlert line) {
        ObjectNode all = mapper.valueToTree(line.toBuilder().effect(line.effectOrDefault()).build());
        var result = mapper.createObjectNode();
        catalog.group(LINE).keySet().forEach(name -> {
            var value = all.path(name);
            if (!("effect".equals(name) && AlertEffect.STEADY.name().equals(value.asString(""))) && !value.isMissingNode() && !value.isNull() && !value.equals(mapper.getNodeFactory().booleanNode(false))) {
                result.set(name, value);
            }
        });
        return result;
    }

    /**
     * Gives {@code control} the list {@code lines}, in place of the one it has for this profile or, with {@code every}, for
     * all profiles; answers how each condition stands.
     */
    String set(ActionCatalog catalog, Place place, String control, List<ObjectNode> lines, boolean every, @Nullable ObjectNode show) {
        var key = key(place, control);
        var kind = ControlConditions.place(place.device(), key);
        must(kind != ControlConditions.Place.NOTHING, "A motor fader has no conditions; zeroWhenMuted in set_output puts it at 0 while muted");
        must(lines.size() <= MAX_LINES, "A control has at most " + MAX_LINES + " conditions");
        var own = place.profile().notificationsOf(key);
        var everywhere = place.device().notificationsOf(key);
        var left = new ArrayList<>(every ? everywhere : own);
        var next = new ArrayList<NotificationAlert>();
        for (var i = 0; i < lines.size(); i++) {
            next.add(keepId(line(catalog, lines.get(i), "Line " + i, kind, isMeter(place, key), hasFace(place, AlertService.templateIndex(key)), every), left));
        }
        must(next.stream().filter(l -> l.trigger() == AlertTrigger.MUTED).count() <= 1, "A control has one MUTED line");
        var shows = place.device().getNotificationShow() == null ? null : place.device().getNotificationShow().get(key);
        if (show != null) {
            catalog.check(show, catalog.group("conditionsShow"), "show");
            must(kind == ControlConditions.Place.COLOR || kind == ControlConditions.Place.LOGO, "show is for colored lights; the others show the top line that is so");
            shows = read(show, NotificationShow.class);
        }
        var response = alerts.setNotifications(place.serial(), place.profile().getName(), key,
                new ControlNotificationsDto(every ? own : next, every ? next : everywhere, shows));
        must(response.getStatus() < 400, "PCPanel refused this change");
        return told(place, key, control, next, kind);
    }

    private NotificationAlert line(ActionCatalog catalog, ObjectNode line, String where, ControlConditions.Place kind, boolean meter, boolean face, boolean every) {
        catalog.check(line, catalog.group(LINE), where);
        must(line.hasNonNull("trigger"), where + " needs a trigger");
        var result = read(line, NotificationAlert.class);
        var trigger = result.trigger();
        var colored = kind == ControlConditions.Place.COLOR || kind == ControlConditions.Place.LOGO;
        if (trigger == AlertTrigger.CONDITION) {
            must(StringUtils.isNotBlank(result.condition()), where + " needs a condition, such as audio.target.muted");
            result = result.toBuilder().condition(ConditionText.withoutSigns(result.condition())).build();
        }
        if (trigger == AlertTrigger.MUTED) {
            must(!every, where + ": MUTED is about the control's actions, so it goes in the profile's own list");
            must(kind == ControlConditions.Place.COLOR || kind == ControlConditions.Place.LIGHT || StringUtils.isNotBlank(result.source()),
                    where + ": MUTED is for the light of a control with actions; use the condition audio.target.muted here");
        }
        must(trigger != AlertTrigger.NOTIFICATION && trigger != AlertTrigger.TASKBAR_FLASH || StringUtils.isNotBlank(result.app()) || StringUtils.isNotBlank(result.source()),
                where + " needs an app");

        only(line, where, "color, blinkColor, periodMs and brightness are for colored lights", Set.of("color", "blinkColor", "periodMs", "brightness"), colored);
        only(line, where, "text is for a display or a button of a virtual device", Set.of(TEXT), face || kind == ControlConditions.Place.DISPLAY);
        only(line, where, "icon is for a button of a virtual device", Set.of(ICON), face);
        must(StringUtils.isBlank(result.icon()) || TemplatePicture.hasIcon(result.icon()), where + ": there is no icon '" + result.icon() + "'; it can be " + String.join(", ", TemplatePicture.icons()));
        only(line, where, "level is for an LED ring or meter", Set.of(LEVEL), kind == ControlConditions.Place.LEVEL);
        only(line, where, "audioSource is for a meter", Set.of(AUDIO_SOURCE), meter);
        only(line, where, "effect is for a light", Set.of("effect"), colored || kind == ControlConditions.Place.LIGHT);
        must(result.effect() != AlertEffect.PULSE || colored, where + ": this light can be STEADY, BLINK or OFF");
        must(result.effect() != AlertEffect.OFF || !colored, where + ": a colored light can be STEADY, BLINK or PULSE");
        must(kind != ControlConditions.Place.DISPLAY || result.isNotification() || StringUtils.isNotBlank(result.text()), where + " needs the text to show");
        must(kind != ControlConditions.Place.LEVEL || StringUtils.isNotBlank(result.level()) || StringUtils.isNotBlank(result.audioSource()),
                where + " needs the level to show" + (meter ? ", or an audioSource" : ""));
        if (colored && StringUtils.isBlank(result.color())) {
            must(trigger == AlertTrigger.MUTED, where + " needs a color");
            result = result.toBuilder().color(NotificationAlert.MUTED_COLOR).build();
        }
        return result.effect() == null ? result.toBuilder().effect(AlertEffect.STEADY).build() : result;
    }

    private static void only(ObjectNode line, String where, String rule, Set<String> fields, boolean allowed) {
        must(allowed || fields.stream().noneMatch(line::hasNonNull), where + ": " + rule);
    }

    /** A line that says what one there says already stays that one, so what it shows now goes on. */
    private static NotificationAlert keepId(NotificationAlert line, List<NotificationAlert> left) {
        for (var i = 0; i < left.size(); i++) {
            var there = left.get(i);
            if (there.toBuilder().effect(there.effectOrDefault()).blink(false).id(null).target(null).build().equals(line)) {
                left.remove(i);
                return there;
            }
        }
        return line;
    }

    /** Whether the icon or text on a control can change: a button of a virtual device. */
    static boolean hasFace(Place place, int index) {
        var layout = place.descriptor().layout();
        return VirtualDevices.isVirtual(place.serial()) && layout != null
                && layout.items().stream().anyMatch(i -> i.index() == index && ("button".equals(i.kind()) || "pad".equals(i.kind())));
    }

    private static boolean isMeter(Place place, String key) {
        var layout = place.descriptor().layout();
        return layout != null && layout.items().stream().anyMatch(i -> i.index() == AlertService.templateIndex(key) && "meter".equals(i.kind()));
    }

    private String told(Place place, String key, String control, List<NotificationAlert> lines, ControlConditions.Place kind) {
        var index = place.descriptor().layout() == null && "logo".equals(key) ? -1 : place.control(control);
        var result = new StringBuilder("Changed the conditions of ").append(index < 0 ? "the logo" : place.label(index)).append('.');
        var scope = states.scope(place.serial(), place.profile(), place.descriptor(), index);
        for (var i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var problems = new ArrayList<TemplateProblemDto>();
            if (line.trigger() == AlertTrigger.CONDITION) {
                if (door.readsValues()) {
                    var given = templates.preview(ConditionText.template(line.condition()), scope);
                    result.append(" Line ").append(i).append(" (").append(line.condition()).append(") is ")
                          .append(ConditionText.verdict(given.output()) == null ? "not so now" : "so now").append(line.disabled() ? ", but switched off." : ".");
                }
                problems.addAll(inspector.conditionProblems(line.condition(), scope));
            }
            if (line.text() != null) {
                problems.addAll(text(line, scope));
            }
            for (var problem : problems) {
                result.append(" Line ").append(i).append(" has a mistake at '").append(problem.text()).append("': ").append(problem.message());
            }
        }
        if ((kind == ControlConditions.Place.COLOR || kind == ControlConditions.Place.LOGO)
            && (place.profile().getLightingConfig() == null || place.profile().getLightingConfig().lightingMode() != LightingMode.CUSTOM)) {
            result.append(" This profile lights the whole panel at once, and then only notifications show; conditions need lightingMode CUSTOM (set_lighting).");
        }
        return result.toString();
    }

    /** The mistakes in a line's text; a notification's own values are only there while it shows. */
    private List<TemplateProblemDto> text(NotificationAlert line, TemplateScope scope) {
        return inspector.problems(line.text(), scope, false).stream().filter(p -> !line.isNotification() || !p.text().contains("notification")).toList();
    }

    private <T> T read(JsonNode tree, Class<T> type) {
        try {
            return mapper.treeToValue(tree, type);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new AgentException("PCPanel can't read this: " + e.getMessage());
        }
    }

    private static void must(boolean right, String otherwise) {
        if (!right) {
            throw new AgentException(otherwise);
        }
    }
}
