package dev.niels.discord.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.UserPrincipal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiscordIpcSecurityTest {
    @Test
    void onlyASocketOfTheUsersOwnIsUsed(@TempDir Path base) throws IOException {
        var socket = Files.createFile(Files.createDirectory(base.resolve("snap.discord")).resolve("discord-ipc-0"));
        var candidate = new DiscordIpcConnections.Candidate(base, socket);
        var me = Files.getOwner(socket);
        UserPrincipal someoneElse = () -> "someone-else";

        assertTrue(DiscordIpcConnections.ownedBy(candidate, me));
        assertFalse(DiscordIpcConnections.ownedBy(candidate, someoneElse));
        assertFalse(DiscordIpcConnections.ownedBy(new DiscordIpcConnections.Candidate(base, base.resolve("discord-ipc-1")), me));
    }

    @Test
    void aFrameIsNeverLargerThanTheCap() throws IOException {
        assertEquals(10, DiscordIpcFraming.checkLength(10));
        assertThrows(IOException.class, () -> DiscordIpcFraming.checkLength(-1));
        assertThrows(IOException.class, () -> DiscordIpcFraming.checkLength(Integer.MAX_VALUE));
    }
}
