package com.getpcpanel.integration.discord;

import com.getpcpanel.integration.IntegrationStateChanged;

/** Fired when someone in your voice channel starts or stops talking, apart from {@link DiscordChangedEvent} as it comes several times a second. */
public record DiscordSpeakingEvent() implements IntegrationStateChanged {
    @Override
    public Source source() {
        return Source.discord;
    }
}
