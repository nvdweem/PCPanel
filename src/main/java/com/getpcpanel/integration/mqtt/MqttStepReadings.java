package com.getpcpanel.integration.mqtt;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.commands.StepReadingSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Reads MQTT topics for actions on a control that sends steps: {@code topic\nproperty}, where the property (dots for
 * nested ones) picks a number out of a JSON message and an empty one takes the message as the number.
 */
@ApplicationScoped
public class MqttStepReadings implements StepReadingSource {
    @Inject MqttService mqtt;
    @Inject ObjectMapper mapper;

    private final Map<String, byte[]> received = new ConcurrentHashMap<>();

    @Override
    public String prefix() {
        return "mqtt:";
    }

    @Override
    @Nullable
    public Double latest(String what) {
        var topic = StringUtils.substringBefore(what, '\n');
        var property = StringUtils.substringAfter(what, '\n');
        mqtt.watch(topic, payload -> received.put(topic, payload));
        var payload = received.get(topic);
        return payload == null ? null : number(payload, property);
    }

    @Nullable
    Double number(byte[] payload, String property) {
        var text = new String(payload, StandardCharsets.UTF_8).strip();
        try {
            if (property.isBlank()) {
                return Double.valueOf(text);
            }
            JsonNode node = mapper.readTree(text);
            for (var part : property.split("\\.")) {
                node = node == null ? null : node.get(part);
            }
            return node == null || !node.isNumber() && !node.isTextual() ? null : Double.valueOf(node.asText());
        } catch (Exception e) {
            return null;
        }
    }
}
