package com.getpcpanel.integration.voicemeeter;

import com.getpcpanel.integration.IntegrationStateChanged;

public record VoiceMeeterConnectedEvent() implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.voicemeeter;
    }
}
