package com.getpcpanel.integration.discord;

import com.getpcpanel.integration.IntegrationStateChanged;

/** Fired on the CDI event bus whenever Discord connection/auth state or voice state changes, so the UI re-reads it. */
public record DiscordChangedEvent() implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.discord;
    }
}
