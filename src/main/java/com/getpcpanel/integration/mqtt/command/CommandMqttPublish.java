package com.getpcpanel.integration.mqtt.command;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.mqtt.MqttService;
import com.getpcpanel.commands.command.CommandValueOutput;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.template.Templates;

import lombok.Getter;
import lombok.ToString;

/**
 * Publishes an MQTT message to {@code topic}. The topic and {@code payload} are templates; <code>{{ value }}</code>
 * is the dial-mapped value (or the configured max on a button press). Uses the
 * existing MQTT connection from settings; a dial stream is debounced by {@link MqttService}.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("mqtt.publish")
@CommandMeta(label = "MQTT publish", category = CommandCategory.system, kinds = {CommandKind.dial, CommandKind.button}, icon = "message-square", legacyIds = {"com.getpcpanel.commands.command.CommandMqttPublish"})
public class CommandMqttPublish extends CommandValueOutput {
    private final String topic;
    private final String payload;
    /** Where a control that sends steps reads the current value: a topic, and a property when the message is JSON. */
    @Nullable private final String readTopic;
    @Nullable private final String readProperty;

    @JsonCreator
    public CommandMqttPublish(
            @JsonProperty("topic") String topic,
            @JsonProperty("payload") String payload,
            @JsonProperty("min") @Nullable Double min,
            @JsonProperty("max") @Nullable Double max,
            @JsonProperty("formula") @Nullable String formula,
            @JsonProperty("dialParams") @Nullable DialCommandParams dialParams,
            @JsonProperty("stepValue") @Nullable Double stepValue,
            @JsonProperty("readTopic") @Nullable String readTopic,
            @JsonProperty("readProperty") @Nullable String readProperty,
            @JsonProperty("wrap") @Nullable Boolean wrap) {
        super(min, max, formula, dialParams, stepValue, wrap);
        this.topic = topic;
        this.payload = payload;
        this.readTopic = readTopic;
        this.readProperty = readProperty;
    }

    @Override
    @Nullable
    public String readingKey() {
        return StringUtils.isBlank(readTopic) ? null : "mqtt:" + readTopic.strip() + '\n' + StringUtils.strip(StringUtils.defaultString(readProperty));
    }

    @Override
    public String sentKey() {
        return "mqtt|" + StringUtils.defaultString(topic);
    }

    @Override
    protected void send(double value, boolean immediate) {
        if (StringUtils.isBlank(topic)) {
            return;
        }
        var scope = TemplateContext.current();
        var body = Templates.renderValue(StringUtils.defaultString(payload), scope, value);
        CdiHelper.getBean(MqttService.class).send(Templates.renderValue(topic, scope, value), body, immediate);
    }

    @Override
    public String buildLabel() {
        return "MQTT: " + StringUtils.defaultString(topic);
    }
}
