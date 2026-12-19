package com.getpcpanel.integration.discord.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.getpcpanel.integration.discord.DiscordSelection;
import com.getpcpanel.integration.discord.DiscordSelectionTestAccess;
import com.getpcpanel.integration.testutil.FakeCdi;

import dev.niels.discord.model.DiscordVoiceUser;

@ResourceLock("cdi")
class CommandDiscordSelectedUserTest {
    private final List<DiscordVoiceUser> members = new ArrayList<>();
    private DiscordSelection selection;

    @BeforeEach
    void setUp() {
        members.clear();
        members.add(new DiscordVoiceUser("1", "alice", "Alice", null, 150, true));
        members.add(new DiscordVoiceUser("2", "bob", "Bob", null, 50, false));
        selection = DiscordSelectionTestAccess.of(() -> List.copyOf(members));
        FakeCdi.register(DiscordSelection.class, selection);
    }

    @AfterEach
    void tearDown() {
        FakeCdi.clear();
    }

    @Test
    void volumeReadsTheSelectedMember() {
        var volume = new CommandDiscordSelectedUserVolume(false, null);

        assertEquals(0.75f, volume.readLevel("dev", 3));
        selection.select("dev", 3, DiscordSelection.NEXT);
        assertEquals(0.25f, volume.readLevel("dev", 3));
        assertEquals("2", volume.levelTarget("dev", 3));
    }

    @Test
    void displayNamesTheSelectedMemberOrNobody() {
        var volume = new CommandDiscordSelectedUserVolume(false, null);

        assertEquals("Alice", volume.displayText("dev", 3));
        members.clear();
        assertEquals(CommandDiscordSelectedUserVolume.NOBODY, volume.displayText("dev", 3));
        assertNull(volume.readLevel("dev", 3));
    }

    @Test
    void muteIsLitWhileTheTargetControlsMemberIsMuted() {
        var mute = new CommandDiscordSelectedUserMute(3, null);

        assertEquals(true, mute.readState("dev", 9));
        selection.select("dev", 3, DiscordSelection.NEXT);
        assertEquals(false, mute.readState("dev", 9));
    }
}
