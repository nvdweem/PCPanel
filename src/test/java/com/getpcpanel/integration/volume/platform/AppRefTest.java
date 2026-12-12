package com.getpcpanel.integration.volume.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.Test;

class AppRefTest {
    @Test
    void aPlainNameHasNoRole() {
        assertEquals(new AppRef("Discord.exe", null), AppRef.parse("Discord.exe"));
    }

    @Test
    void aRoleFollowsTheSeparator() {
        assertEquals(new AppRef("Discord.exe", "renderer"), AppRef.parse("Discord.exe|renderer"));
        assertEquals(new AppRef("chrome.exe", "gpu-process"), AppRef.parse("chrome.exe|gpu-process"));
    }

    @Test
    void aNameThatContainsTheSeparatorStaysWhole() {
        assertEquals(new AppRef("News | Browser", null), AppRef.parse("News | Browser"));
        assertEquals(new AppRef("A|B.exe", null), AppRef.parse("A|B.exe"));
        assertEquals(new AppRef("|audio", null), AppRef.parse("|audio"));
    }

    @Test
    void aRoleIsShownByWhatItPlaysWhereThatIsKnown() {
        assertEquals("Discord.exe · voice", AppRef.label("Discord.exe|renderer"));
        assertEquals("DiscordCanary.exe · app sounds", AppRef.label("DiscordCanary.exe|audio"));
        assertEquals("chrome.exe · audio", AppRef.label("chrome.exe|audio"));
        assertEquals("Spotify.exe", AppRef.label("Spotify.exe"));
        assertEquals(java.util.List.of("Discord.exe · voice", "game.exe"), AppRef.labels(java.util.List.of("Discord.exe|renderer", "game.exe")));
    }

    @Test
    void aSessionWithoutARoleAnswersToItsPlainNameOnly() {
        var session = new AudioSession(null, 7, new File("Discord.exe"), "Discord", null, 1f, false);

        assertTrue(session.matches("Discord.exe"));
        assertTrue(session.matches("discord"));
        assertFalse(session.matches("Discord.exe|audio"));
    }

    @Test
    void aSessionAnswersToItsOwnRole() {
        var session = new AudioSession(null, 7, new File("Discord.exe"), "Discord", null, 1f, false) {
            @Override
            public String role() {
                return "audio";
            }
        };

        assertTrue(session.matches("Discord.exe"));
        assertTrue(session.matches("Discord.exe|audio"));
        assertTrue(session.matches("discord|audio"));
        assertFalse(session.matches("Discord.exe|renderer"));
        assertFalse(session.matches("Spotify.exe|audio"));
    }
}
