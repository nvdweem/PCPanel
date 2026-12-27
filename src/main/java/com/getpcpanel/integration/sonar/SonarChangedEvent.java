package com.getpcpanel.integration.sonar;

import com.getpcpanel.integration.IntegrationStateChanged;

/** Sonar state changed: a mute flipped, levels were polled, or the mode was found or lost. Observed by {@code MuteColorService}. */
public record SonarChangedEvent() implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.sonar;
    }
}
