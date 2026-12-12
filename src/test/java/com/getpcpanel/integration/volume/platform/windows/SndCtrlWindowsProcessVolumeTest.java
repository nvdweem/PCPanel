package com.getpcpanel.integration.volume.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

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

    private static final int VOICE_PID = 61948;
    private static final int SOUNDS_PID = 63356;

    private static RecordingSndCtrl withDiscordInACall() {
        var snd = new RecordingSndCtrl();
        var game = (WindowsAudioDevice) snd.deviceAdded("Game (Elgato Virtual Audio)", GAME_ID, 1f, false, DataFlow.dfRender.ordinal());
        var browsers = (WindowsAudioDevice) snd.deviceAdded("Browsers (Elgato Virtual Audio)", BROWSERS_ID, 1f, false, DataFlow.dfRender.ordinal());
        game.roles = browsers.roles = pid -> switch (pid) {
            case VOICE_PID -> "renderer";
            case SOUNDS_PID -> "audio";
            default -> "main";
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
