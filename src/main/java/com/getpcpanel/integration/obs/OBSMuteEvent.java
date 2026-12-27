package com.getpcpanel.integration.obs;

import com.getpcpanel.integration.IntegrationStateChanged;

public record OBSMuteEvent(String input, boolean muted) implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.obs;
    }
}
