package com.getpcpanel.integration.discord;

import java.util.List;
import java.util.function.Supplier;

import dev.niels.discord.model.DiscordVoiceUser;

/** Builds a {@link DiscordSelection} without a container, for tests outside its package. */
public final class DiscordSelectionTestAccess {
    private DiscordSelectionTestAccess() {
    }

    public static DiscordSelection of(Supplier<List<DiscordVoiceUser>> members) {
        return new DiscordSelection(members, "self", e -> { });
    }
}
