package com.getpcpanel.integration.obs;

import com.getpcpanel.integration.IntegrationStateChanged;

public record OBSConnectEvent(boolean connected) implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.obs;
    }
}
