package com.getpcpanel.commands;

import java.util.List;

import javax.annotation.Nullable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.quarkus.arc.All;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** The current values that actions on a control that sends steps read, from every {@link StepReadingSource}. */
@ApplicationScoped
public class StepReadings {
    @Inject
    @All
    List<StepReadingSource> sources;

    /** The current value for a step on {@code key}: a source that is asked is asked now. */
    @Nullable
    public Double read(String key) {
        for (var source : sources) {
            if (key.startsWith(source.prefix())) {
                return source.read(key.substring(source.prefix().length()));
            }
        }
        return null;
    }

    /**
     * The number in {@code text}: the whole text, or with {@code property} (dots for nested ones) the property of the JSON
     * it holds; null when there is none.
     */
    @Nullable
    public static Double number(ObjectMapper mapper, String text, String property) {
        try {
            if (property.isBlank()) {
                return Double.valueOf(text.strip());
            }
            JsonNode node = mapper.readTree(text);
            for (var part : property.strip().split("\\.")) {
                node = node == null ? null : node.get(part);
            }
            return node == null || !node.isNumber() && !node.isTextual() ? null : Double.valueOf(node.asText());
        } catch (Exception e) {
            return null;
        }
    }

    /** The value last received for {@code key} (a source's prefix and what it reads), or null. */
    @Nullable
    public Double latest(String key) {
        for (var source : sources) {
            if (key.startsWith(source.prefix())) {
                return source.latest(key.substring(source.prefix().length()));
            }
        }
        return null;
    }
}
