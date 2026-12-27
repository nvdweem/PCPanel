package com.getpcpanel.integration.volume.platform;

import com.getpcpanel.integration.IntegrationStateChanged;

public record AudioDeviceEvent(AudioDevice device, EventType eventType) implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.audio;
    }
}
