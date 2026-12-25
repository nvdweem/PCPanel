package com.getpcpanel.integration.homeassistant.command;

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
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.template.Templates;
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
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("homeassistant.value")
@CommandMeta(label = "Home Assistant — perform action with a value", category = CommandCategory.integration, kinds = {CommandKind.dial}, integration = "homeassistant", icon = "house", legacyIds = {"com.getpcpanel.homeassistant.command.CommandHomeAssistantValue"})
public class CommandHomeAssistantValue extends CommandHomeAssistant implements DialAction, SteppedOutput {
    private final String action;
    @Nullable private final Double min;
    @Nullable private final Double max;
    @Nullable private final String formula;
    private final DialCommandParams dialParams;
    @Nullable private final Double stepValue;
    /** Where a control that sends steps reads the current value: an entity, and its attribute (empty: its state). */
    @Nullable private final String readEntity;
    @Nullable private final String readAttribute;
    @Nullable private final Boolean wrap;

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
        }
        var yaml = Templates.renderValue(action, TemplateContext.current(), value);
        // A moving dial fires a stream of events; the throttle (configurable on the HA settings page)
        // sends the first instantly, gates the middle, and guarantees the final value. Keyed by a stable
        // value (server + action) rather than `this`: a fresh command instance is deserialized on every
        // profile edit/reload, so an identity key would strand a dead entry in the shared Debouncer map.
        // (A plain String, not a record — a nested record here would be scraped into the generated TS.)
        service().callActionThrottled("ha " + server + ' ' + action, server, yaml);
    }

    @Override
    public String buildLabel() {
        return "HA: " + StringUtils.substringBefore(StringUtils.defaultString(action).strip(), "\n");
    }
}
