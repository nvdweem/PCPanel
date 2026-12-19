package com.getpcpanel.integration.discord.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.niels.discord.model.DiscordVoiceSettings;
import dev.niels.discord.model.DiscordVoiceUser;

class CommandDiscordVolumeLevelTest {
    private static final DiscordVoiceSettings SETTINGS = new DiscordVoiceSettings(false, false, 50, 150);
    private static final List<DiscordVoiceUser> USERS = List.of(new DiscordVoiceUser("42", "alice", "Alice", null, 100, false));
    private static final Map<String, String> IDS = Map.of("alice", "42");

    private static Float level(String target) {
        return CommandDiscordVolume.levelOf(target, SETTINGS, USERS, IDS::get);
    }

    @Test
    void micReadsInputVolumeOutOfHundred() {
        assertEquals(0.5f, level(null));
        assertEquals(0.5f, level(CommandDiscordVolume.MIC));
    }

    @Test
    void outputReadsOutputVolumeOutOfTwoHundred() {
        assertEquals(0.75f, level(CommandDiscordVolume.OUTPUT));
    }

    @Test
    void userReadsTheirVolumeOutOfTwoHundred() {
        assertEquals(0.5f, level("alice"));
    }

    @Test
    void unknownIsNull() {
        assertNull(level("bob"));
        assertNull(CommandDiscordVolume.levelOf(null, DiscordVoiceSettings.EMPTY, List.of(), id -> null));
    }
}
