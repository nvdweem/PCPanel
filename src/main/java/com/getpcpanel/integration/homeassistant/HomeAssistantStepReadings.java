package com.getpcpanel.integration.homeassistant;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.StepReadingSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Reads Home Assistant entities for actions that go on from their current value: {@code server\nentity\nattribute}, the
 * attribute empty for the entity's state. {@link HomeAssistantStates} follows them, so the value is the one Home
 * Assistant told last.
 */
@ApplicationScoped
public class HomeAssistantStepReadings implements StepReadingSource {
    @Inject HomeAssistantStates states;

    @Override
    public String prefix() {
        return "ha:";
    }

    @Override
    @Nullable
    public Double latest(String what) {
        var parts = what.split("\n", -1);
        var state = parts.length > 1 ? states.state(StringUtils.trimToNull(parts[0]), parts[1]) : null;
        return state == null ? null : state.number(parts.length > 2 ? parts[2] : null);
    }
}
