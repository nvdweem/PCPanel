package com.getpcpanel.integration.homeassistant;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.StepReadingSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Reads Home Assistant entities for actions on a control that sends steps: {@code server\nentity\nattribute}, the
 * attribute empty for the entity's state. Home Assistant is asked again at most every {@link #REFRESH_MS}, in the
 * background; until its first answer there is nothing to go on.
 */
@ApplicationScoped
public class HomeAssistantStepReadings implements StepReadingSource {
    static final long REFRESH_MS = 1000;

    @Inject HomeAssistantService service;

    private final Map<String, Reading> readings = new ConcurrentHashMap<>();

    @Override
    public String prefix() {
        return "ha:";
    }

    @Override
    @Nullable
    public Double latest(String what) {
        var parts = what.split("\n", -1);
        var now = System.currentTimeMillis();
        var reading = readings.get(what);
        if (reading == null || now - reading.asked() >= REFRESH_MS) {
            var client = service.resolve(StringUtils.trimToNull(parts[0]));
            if (client != null && parts.length > 1) {
                readings.put(what, new Reading(reading == null ? null : reading.value(), now));
                client.number(parts[1], parts.length > 2 ? parts[2] : "").thenAccept(value -> {
                    if (value != null) {
                        readings.put(what, new Reading(value, now));
                    }
                });
            }
        }
        return reading == null ? null : reading.value();
    }

    private record Reading(@Nullable Double value, long asked) {
    }
}
