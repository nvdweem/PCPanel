package com.getpcpanel.integration.discord;

/** Control {@code control} of device {@code serial} acts on another Discord voice channel member now. */
public record DiscordSelectionChangedEvent(String serial, int control) {
}
