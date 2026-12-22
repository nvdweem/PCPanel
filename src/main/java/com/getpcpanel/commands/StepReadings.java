package com.getpcpanel.commands;

import java.util.List;

import javax.annotation.Nullable;

import io.quarkus.arc.All;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** The current values that actions on a control that sends steps read, from every {@link StepReadingSource}. */
@ApplicationScoped
public class StepReadings {
    @Inject
    @All
    List<StepReadingSource> sources;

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
