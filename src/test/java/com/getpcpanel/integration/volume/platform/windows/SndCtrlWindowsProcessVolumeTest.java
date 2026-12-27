package com.getpcpanel.integration.volume.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import jakarta.enterprise.inject.Vetoed;

import com.getpcpanel.integration.volume.platform.DataFlow;
import com.getpcpanel.integration.volume.platform.MuteType;

/**
 * Which sessions an App-volume action reaches. No device (the default) reaches the app on every output, as on Linux
 * and macOS and as App mute does — Wave Link, for one, plays a browser through its own Browsers device rather than
 * the default one.
 */
class SndCtrlWindowsProcessVolumeTest {
    private static final String GAME_ID = "game-default";
    private static final String BROWSERS_ID = "browsers";

    @Test
    void noDeviceMeansEveryOutput() {
        var snd = withEdgeOnTwoDevices();

        snd.setProcessVolume("msedge.exe", "", 0.4f);

        assertEquals(List.of(GAME_ID + ":1", BROWSERS_ID + ":2"), snd.set);
    }

    @Test
    void aChosenDeviceStaysScoped() {
        var snd = withEdgeOnTwoDevices();

        snd.setProcessVolume("msedge.exe", BROWSERS_ID, 0.4f);

        assertEquals(List.of(BROWSERS_ID + ":2"), snd.set);
    }

    @Test
    void muteWithoutADeviceReachesEveryDevice() {
        var snd = withEdgeOnTwoDevices();

        snd.muteProcesses(Set.of("msedge.exe"), MuteType.mute);

        assertEquals(List.of(GAME_ID + ":1", BROWSERS_ID + ":2"), snd.muted);
    }

    @Test
    void muteOnAChosenDeviceStaysScoped() {
        var snd = withEdgeOnTwoDevices();

        snd.muteProcesses(Set.of("msedge.exe"), BROWSERS_ID, MuteType.mute);

        assertEquals(List.of(BROWSERS_ID + ":2"), snd.muted);
    }

    @Test
    void muteOnTheDefaultDeviceFollowsTheDefault() {
        var snd = withEdgeOnTwoDevices();

        snd.muteProcesses(Set.of("msedge.exe"), "default", MuteType.mute);

        assertEquals(List.of(GAME_ID + ":1"), snd.muted);
    }

    @Test
    void aRoleLimitsTheAppToThatProcess() {
        var snd = withDiscordInACall();

        snd.setProcessVolume("Discord.exe|renderer", "", 0.4f);
        snd.muteProcesses(Set.of("Discord.exe|audio"), MuteType.mute);

        assertEquals(List.of(GAME_ID + ":" + VOICE_PID), snd.set);
        assertEquals(List.of(BROWSERS_ID + ":" + SOUNDS_PID), snd.muted);
    }

    @Test
    void theAppWithoutARoleIsAllItsProcesses() {
        var snd = withDiscordInACall();

        snd.setProcessVolume("Discord.exe", "", 0.4f);

        assertEquals(List.of(GAME_ID + ":" + VOICE_PID, BROWSERS_ID + ":" + SOUNDS_PID), snd.set);
    }

    @Test
    void anAppPlayingFromSeveralProcessesOffersItsRoles() {
        var snd = withDiscordInACall();

        assertEquals(Map.of("Discord.exe", List.of("audio", "renderer")), snd.sessionRoles());
    }

    @Test
    void rolesStayOfferedAfterTheSessionEnds() {
        var snd = withDiscordInACall();
        snd.sessionRoles();

        ((WindowsAudioDevice) snd.getDevice(GAME_ID)).removeSession(21, VOICE_PID);

        assertEquals(Map.of("Discord.exe", List.of("audio", "renderer")), snd.sessionRoles());
    }

    /** Reads the app from a Windows path, which only splits into folder and file name on Windows. */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWebViewSessionBelongsToItsApp() {
        var snd = withTeamsAndWhatsApp();

        snd.setProcessVolume("ms-teams.exe|audio", "", 0.3f);

        assertEquals(List.of(GAME_ID + ":" + TEAMS_WEB_PID), snd.set);
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void theWebViewAppWithoutARoleIsAllItsProcesses() {
        var snd = withTeamsAndWhatsApp();

        snd.muteProcesses(Set.of("ms-teams.exe"), MuteType.mute);

        assertEquals(Set.of(GAME_ID + ":" + TEAMS_WEB_PID, GAME_ID + ":" + TEAMS_PID), Set.copyOf(snd.muted));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void msEdgeWebViewStillNamesEveryWebViewApp() {
        var snd = withTeamsAndWhatsApp();

        snd.setProcessVolume("msedgewebview2.exe", "", 0.3f);

        assertEquals(Set.of(GAME_ID + ":" + TEAMS_WEB_PID, GAME_ID + ":" + WHATSAPP_WEB_PID), Set.copyOf(snd.set));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWebViewAppOffersItsRolesUnderItsOwnName() {
        var snd = withTeamsAndWhatsApp();

        assertEquals(Map.of("ms-teams.exe", List.of("audio", "main")), snd.sessionRoles());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWebViewSessionGoesByItsAppAndAnswersToBoth() {
        var snd = withTeamsAndWhatsApp();
        var session = ((WindowsAudioDevice) snd.getDevice(GAME_ID)).getSessions().get(TEAMS_WEB_PID);

        assertEquals("ms-teams.exe", session.executable().getName());
        assertEquals("Microsoft Teams", session.title());
        assertEquals("msedgewebview2.exe", session.ownExecutable().getName());
        assertTrue(session.matches("ms-teams.exe|audio"));
        assertTrue(session.matches("msedgewebview2.exe"));
        assertFalse(session.matches("ms-teams.exe|main"));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aWebViewAppWithoutAProductNameGoesByItsExecutable() {
        var snd = withTeamsAndWhatsApp();
        var session = ((WindowsAudioDevice) snd.getDevice(GAME_ID)).getSessions().get(WHATSAPP_WEB_PID);

        assertEquals("WhatsApp.Root.exe", session.title());
    }

    private static final int TEAMS_PID = 42000;
    private static final int TEAMS_WEB_PID = 44472;
    private static final int WHATSAPP_WEB_PID = 10572;
    private static final String WEBVIEW_PRODUCT = "Microsoft Edge WebView2";

    private static RecordingSndCtrl withTeamsAndWhatsApp() {
        var snd = new RecordingSndCtrl();
        var game = (WindowsAudioDevice) snd.deviceAdded("Game (Elgato Virtual Audio)", GAME_ID, 1f, false, DataFlow.dfRender.ordinal());
        game.origins = pid -> switch (pid) {
            case TEAMS_WEB_PID -> new ProcessOrigin("audio", new File("C:\\Program Files\\WindowsApps\\MSTeams\\ms-teams.exe"), "Microsoft Teams");
            case WHATSAPP_WEB_PID -> new ProcessOrigin("audio", new File("WhatsApp.Root.exe"));
            default -> ProcessOrigin.MAIN;
        };
        var webView = "C:\\Program Files (x86)\\Microsoft\\EdgeWebView\\Application\\msedgewebview2.exe";
        game.addSession(31, TEAMS_WEB_PID, webView, WEBVIEW_PRODUCT, null, 1f, false);
        game.addSession(32, TEAMS_PID, "C:\\Program Files\\WindowsApps\\MSTeams\\ms-teams.exe", "", null, 1f, false);
        game.addSession(33, WHATSAPP_WEB_PID, webView, WEBVIEW_PRODUCT, null, 1f, false);
        return snd;
    }

    private static final int VOICE_PID = 61948;
    private static final int SOUNDS_PID = 63356;

    private static RecordingSndCtrl withDiscordInACall() {
        var snd = new RecordingSndCtrl();
        var game = (WindowsAudioDevice) snd.deviceAdded("Game (Elgato Virtual Audio)", GAME_ID, 1f, false, DataFlow.dfRender.ordinal());
        var browsers = (WindowsAudioDevice) snd.deviceAdded("Browsers (Elgato Virtual Audio)", BROWSERS_ID, 1f, false, DataFlow.dfRender.ordinal());
        game.origins = browsers.origins = pid -> switch (pid) {
            case VOICE_PID -> ProcessOrigin.role("renderer");
            case SOUNDS_PID -> ProcessOrigin.role("audio");
            default -> ProcessOrigin.MAIN;
        };
        game.addSession(21, VOICE_PID, "Discord.exe", "Discord", null, 1f, false);
        browsers.addSession(22, SOUNDS_PID, "Discord.exe", "Discord", null, 1f, false);
        browsers.addSession(23, 3, "Spotify.exe", "Spotify", null, 0.8f, false);
        return snd;
    }

    private static RecordingSndCtrl withEdgeOnTwoDevices() {
        var snd = new RecordingSndCtrl();
        var game = (WindowsAudioDevice) snd.deviceAdded("Game (Elgato Virtual Audio)", GAME_ID, 1f, false, DataFlow.dfRender.ordinal());
        var browsers = (WindowsAudioDevice) snd.deviceAdded("Browsers (Elgato Virtual Audio)", BROWSERS_ID, 1f, false, DataFlow.dfRender.ordinal());
        snd.setDefaultDevice(GAME_ID, DataFlow.dfRender.ordinal(), 1);
        game.addSession(11, 1, "msedge.exe", "Edge", null, 1f, false);
        browsers.addSession(12, 2, "msedge.exe", "Edge", null, 0.8f, false);
        browsers.addSession(13, 3, "Spotify.exe", "Spotify", null, 0.8f, false);
        return snd;
    }

    /** Records the sessions the real class would hand to the DLL, so no native library is needed. */
    @Vetoed
    private static final class RecordingSndCtrl extends SndCtrlWindows {
        private final List<String> set = new ArrayList<>();
        private final List<String> muted = new ArrayList<>();

        @Override
        public void muteProcess(WindowsAudioSession session, MuteType mute) {
            muted.add(session.device().id() + ":" + session.pid());
        }

        @Override
        public void setProcessVolume(WindowsAudioSession session, float volume) {
            set.add(session.device().id() + ":" + session.pid());
        }
    }
}
