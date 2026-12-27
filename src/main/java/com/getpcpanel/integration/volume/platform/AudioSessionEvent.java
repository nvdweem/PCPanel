package com.getpcpanel.integration.volume.platform;

import com.getpcpanel.integration.IntegrationStateChanged;

public record AudioSessionEvent(AudioSession session, EventType eventType) implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.audio;
    }
}
