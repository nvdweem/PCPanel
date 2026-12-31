package com.getpcpanel.integration.homeassistant.command;

import lombok.AccessLevel;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.getpcpanel.integration.homeassistant.HomeAssistantStates;
import com.getpcpanel.integration.homeassistant.HaActionYaml;
import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.commands.SteppedOutput;
import com.getpcpanel.commands.ValueSteps;
import com.getpcpanel.commands.StepReadings;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.template.Templates;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.util.ValueInterpolator;

import lombok.Getter;
import lombok.ToString;

/**
 * Dial action that performs a Home Assistant action with a numeric value derived from the analog
 * position. The user pastes the action YAML (from HA's Developer Tools → Actions) and writes
 * <code>{{ value }}</code> wherever the mapped number should go. The dial's normalized position
 * {@code x} (0..1, after trim/invert/range) is translated to that number either linearly between
 * {@code min} and {@code max}, or via the {@code formula} (with {@code x} the 0..1 position), then
 * substituted into the YAML before it is sent. On a control that sends steps the number moves between {@code min} and
 * {@code max} by {@code stepValue} per step instead, from the entity's state or attribute when it is filled in ({@link ValueSteps}).
 * With an entity to read, the control's level is what it says, so a motor fader follows it.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("homeassistant.value")
@CommandMeta(label = "Home Assistant — perform action with a value", category = CommandCategory.integration, kinds = {CommandKind.dial}, integration = "homeassistant", icon = "house", legacyIds = {"com.getpcpanel.homeassistant.command.CommandHomeAssistantValue"})
public class CommandHomeAssistantValue extends CommandHomeAssistant implements DialAction, LevelReadable, SteppedOutput {
    private final String action;
    @Nullable private final Double min;
    @Nullable private final Double max;
    @Nullable private final String formula;
    private final DialCommandParams dialParams;
    @Nullable private final Double stepValue;
    /** Where it reads the current value: an entity, and its attribute (empty: its state). */
    @Nullable private final String readEntity;
    @Nullable private final String readAttribute;
    @Nullable private final Boolean wrap;
    /** What the action's YAML names, read from it once: a display asks for the name many times a second. */
    @JsonIgnore @Getter(AccessLevel.NONE) @ToString.Exclude @Nullable private HaActionYaml.Target name;

    @JsonCreator
    public CommandHomeAssistantValue(
            @JsonProperty("server") @Nullable String server,
            @JsonProperty("action") String action,
            @JsonProperty("min") @Nullable Double min,
            @JsonProperty("max") @Nullable Double max,
            @JsonProperty("formula") @Nullable String formula,
            @JsonProperty("dialParams") DialCommandParams dialParams,
            @JsonProperty("stepValue") @Nullable Double stepValue,
            @JsonProperty("readEntity") @Nullable String readEntity,
            @JsonProperty("readAttribute") @Nullable String readAttribute,
            @JsonProperty("wrap") @Nullable Boolean wrap) {
        super(server);
        this.action = action;
        this.min = min;
        this.max = max;
        this.formula = formula;
        this.dialParams = dialParams;
        this.stepValue = stepValue;
        this.readEntity = readEntity;
        this.readAttribute = readAttribute;
        this.wrap = wrap;
    }

    @Override
    @Nullable
    public String readingKey() {
        return StringUtils.isBlank(readEntity) ? null
                : "ha:" + StringUtils.defaultString(server) + '\n' + readEntity.strip() + '\n' + StringUtils.strip(StringUtils.defaultString(readAttribute));
    }

    @Override
    public String sentKey() {
        return "ha|" + StringUtils.defaultString(action);
    }

    /** What this control set last, while Home Assistant may still tell the value from before, else what it reads. */
    @Override
    @Nullable
    public Float readLevel() {
        var reading = readingKey();
        if (reading == null) {
            return null;
        }
        var value = service().justSent(throttleKey());
        if (value == null) {
            value = CdiHelper.getBean(StepReadings.class).latest(reading);
        }
        var position = value == null ? null : ValueInterpolator.position(value, min, max, formula);
        return position == null ? null : position.floatValue();
    }

    /** A stable value rather than this action: a new one is made from every edited or reloaded profile. */
    private String throttleKey() {
        return "ha " + server + ' ' + action;
    }

    @Override
    public void execute(DialActionParameters context) {
        if (StringUtils.isBlank(action)) {
            return;
        }
        var steps = context.dial().steps();
        double value;
        if (steps != null) {
            var next = ValueSteps.next(steps.serial(), steps.knob(), this, steps.ticks());
            if (next == null) {
                return;
            }
            value = next;
        } else {
            var x = context.dial().getValue(this, 0f, 1f); // normalized 0..1, honoring trim/invert/range
            value = ValueInterpolator.translate(x, min, max, formula);
            if (!Double.isFinite(value)) {
                return; // the formula has no outcome at this position
            }
        }
        var yaml = HaActionYaml.filledIn(Templates.renderValueSegments(action, TemplateContext.current(), value));
        if (yaml == null) {
            service().refused();
            return;
        }
        // A moving dial fires a stream of events; the throttle (configurable on the HA settings page)
        // sends the first instantly, gates the middle, and guarantees the final value. Keyed by a stable
        // value (server + action) rather than `this`: a fresh command instance is deserialized on every
        // profile edit/reload, so an identity key would strand a dead entry in the shared Debouncer map.
        // (A plain String, not a record — a nested record here would be scraped into the generated TS.)
        if (readingKey() != null) {
            service().sent(throttleKey(), value);
        }
        service().callActionThrottled(throttleKey(), server, yaml);
    }

    @Override
    public String buildLabel() {
        if (name == null) {
            name = HaActionYaml.target(action);
        }
        var entity = StringUtils.isNotBlank(readEntity) ? readEntity.strip() : name.entity();
        if (entity == null) {
            return name.action();
        }
        var state = CdiHelper.getBean(HomeAssistantStates.class).state(server, entity);
        var friendly = state == null ? null : state.attributes().get("friendly_name");
        return friendly == null ? HaActionYaml.readable(entity) : String.valueOf(friendly);
    }
}
