package com.getpcpanel.integration.volume.choose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.platform.AudioApp;

/** What the choose-app picker lists, and how its rows match a dial's App volume names. */
class ChooseAppListTest {
    @Test
    void teamsIsOfferedPerRoleBeforeItWasHeardFromEach() {
        var apps = ChooseAppService.withRoles(List.of(new AudioApp("ms-teams.exe", "Microsoft Teams", true)), Map.of());
        assertEquals(List.of("ms-teams.exe", "ms-teams.exe|audio", "ms-teams.exe|main"), apps.stream().map(AudioApp::name).toList());
        assertEquals("Microsoft Teams", apps.get(1).label());
    }

    @Test
    void anAppHeardFromSeveralProcessesIsOfferedPerRole() {
        var apps = ChooseAppService.withRoles(List.of(new AudioApp("chrome.exe", "chrome.exe", false)), Map.of("Chrome.exe", List.of("gpu", "utility")));
        assertEquals(List.of("chrome.exe", "chrome.exe|gpu", "chrome.exe|utility"), apps.stream().map(AudioApp::name).toList());
    }

    @Test
    void discordsRolesAreNamedByWhatTheyPlay() {
        var apps = ChooseAppService.withRoles(List.of(new AudioApp("Discord.exe", "Discord", true)), Map.of("Discord.exe", List.of("renderer", "audio")));
        assertEquals(3, apps.size(), "known and heard roles are offered once");
        assertEquals("VOICE", new AppTarget(apps.get(1)).detail());
        assertEquals("APP SOUNDS", new AppTarget(apps.get(2)).detail());
        assertEquals(AppTarget.PLAYING, new AppTarget(apps.get(0)).detail());
    }

    @Test
    void aRoleIsItsOwnTarget() {
        assertTrue(ChooseAppAssignment.same("Discord.exe|renderer", "discord|renderer"));
        assertFalse(ChooseAppAssignment.same("Discord.exe|renderer", "Discord.exe"));
        assertFalse(ChooseAppAssignment.same("Discord.exe|renderer", "Discord.exe|audio"));
        assertTrue(ChooseAppAssignment.same("Spotify", "spotify.exe"));
    }

    @Test
    void aDialsRoleWithoutSoundIsListedByItsAppName() {
        var apps = ChooseAppService.candidates(List.of(), List.of("Discord.exe|renderer"));
        assertEquals("Discord.exe", apps.getFirst().label());
        assertEquals("VOICE", new AppTarget(apps.getFirst()).detail());
    }
}
