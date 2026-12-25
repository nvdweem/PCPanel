package com.getpcpanel.integration.volume;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.DeviceHolder.DeviceAndDial;
import com.getpcpanel.integration.dialvalue.command.CommandSetDialValue;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.integration.volume.platform.ISndCtrl;

import one.util.streamex.EntryStream;
import one.util.streamex.StreamEx;

class NewSessionVolumeServiceTest {
    private final NewSessionVolumeService sut = new NewSessionVolumeService();

    private static AudioSessionEvent event(String executable, String title) {
        return new AudioSessionEvent(new AudioSession(null, 1234, new File(executable), title, null, 1f, false), EventType.ADDED);
    }

    private static CommandVolumeProcess binding(String device, String... processNames) {
        return new CommandVolumeProcess(List.of(processNames), device, false, null);
    }

    @Test
    void matchesExecutableOrTitle() {
        var zen = event("zen-bin", "Zen");

        assertTrue(sut.isProcessAndDevice(zen, binding("", "chromium", "zen", "chrome")));
        assertTrue(sut.isProcessAndDevice(zen, binding("", "zen-bin")));
        assertTrue(sut.isProcessAndDevice(zen, binding("", "ZEN")));
        assertFalse(sut.isProcessAndDevice(zen, binding("", "chromium", "chrome")));
    }

    @Test
    void ignoresTrailingExe() {
        var game = event("deadlock.exe", "deadlock.exe");

        assertTrue(sut.isProcessAndDevice(game, binding("", "Deadlock")));
        assertTrue(sut.isProcessAndDevice(game, binding("", "deadlock.exe")));
    }

    @Test
    void honoursDeviceScope() {
        var mpv = event("mpv", "mpv");

        assertTrue(sut.isProcessAndDevice(mpv, binding("", "mpv")), "blank is every device");
        assertTrue(sut.isProcessAndDevice(mpv, binding("*", "mpv")));
        assertTrue(sut.isProcessAndDevice(mpv, binding("alsa_output.pci-0000_0c_00.4", "mpv")), "the platform does not say where it plays");

        var onBrowsers = new AudioSessionEvent(new AudioSession(null, 1234, new File("msedge.exe"), "Edge", null, 1f, false) {
            @Override
            public String deviceId() {
                return "browsers";
            }
        }, EventType.ADDED);
        assertTrue(sut.isProcessAndDevice(onBrowsers, binding("browsers", "msedge")));
        assertFalse(sut.isProcessAndDevice(onBrowsers, binding("speakers", "msedge")));
    }

    @Test
    void blankNamesMatchNothing() {
        var sparse = event("/", "Spotify");

        assertFalse(sut.isProcessAndDevice(sparse, binding("")));
        assertFalse(sut.isProcessAndDevice(sparse, binding("", ".exe")));
        assertTrue(sut.isProcessAndDevice(sparse, binding("", "Spotify")));
    }

    /**
     * A binding is matched with the session's own match keys, so a platform identifier that is neither the
     * executable nor the title (on PulseAudio: the portal app id) still restores the volume.
     */
    @Test
    void honoursPlatformSpecificMatchKeys() {
        var spotify = new AudioSession(null, 1234, new File("/"), "Spotify", null, 1f, false) {
            @Override
            protected Collection<String> matchKeys() {
                return StreamEx.of(super.matchKeys()).append("com.spotify.Client").toList();
            }
        };
        var event = new AudioSessionEvent(spotify, EventType.ADDED);

        assertTrue(sut.isProcessAndDevice(event, binding("", "Spotify")), "the title still matches");
        assertTrue(sut.isProcessAndDevice(event, binding("", "com.spotify.Client")), "the portal app id must match too");
        assertFalse(sut.isProcessAndDevice(event, binding("", "com.other.Client")));
    }

    /**
     * The focus dial stores a volume under the focused window's identifier, which is rarely the stream's
     * executable name - the stored volume must still be found when the app's stream appears.
     */
    @Test
    void storedFocusVolumeMatchesOnAnyIdentifier() {
        // The focused window reports "Zen"; the stream it produces is the binary "zen-bin".
        sut.handleFocusVolumeRequest("Zen", 0.42f);
        assertEquals(Optional.of("zen"), sut.storedFocusTarget(event("zen-bin", "Zen").session()));

        // A Proton window is named after the game, its stream after the .exe.
        sut.handleFocusVolumeRequest("Deadlock", 0.42f);
        assertEquals(Optional.of("deadlock"), sut.storedFocusTarget(event("deadlock.exe", "deadlock.exe").session()));

        // An unrelated stream must not pick up either stored volume.
        assertEquals(Optional.empty(), sut.storedFocusTarget(event("mpv", "mpv").session()));
    }

    /** The setting decides for every app; an app in the exception list gets the opposite. */
    @Test
    void exceptionsInvertTheSetting() {
        var s = new Save();
        sut.save = new SaveService() {
            @Override
            public Save get() {
                return s;
            }
        };
        var edge = event("msedge.exe", "Microsoft Edge").session();
        var spotify = event("Spotify.exe", "Spotify").session();
        s.setNewAppsAtDialLevelExceptions(List.of("msedge"));

        s.setNewAppsAtDialLevel(false);
        assertTrue(sut.applies(edge), "off, but msedge is an exception");
        assertFalse(sut.applies(spotify));

        s.setNewAppsAtDialLevel(true);
        assertFalse(sut.applies(edge), "on, but msedge is an exception");
        assertTrue(sut.applies(spotify));
    }

    /**
     * On Windows, setting a session's volume reports a change back even when the value stays the same. Force volume
     * must react to the app changing its volume, not to that echo, or it re-applies forever.
     */
    @Test
    void onlyAChangedVolumeCountsAsAChange() {
        var session = new AudioSession(null, 1234, new File("firefox.exe"), "Firefox", null, 0.64f, false) {
            void setVolume(float v) {
                setVolumeNoTrigger(v);
            }
        };

        assertTrue(sut.volumeChanged(session), "the first sighting");
        assertFalse(sut.volumeChanged(session), "the same volume again: an echo, or a title or icon change");
        session.setVolume(0.9f);
        assertTrue(sut.volumeChanged(session), "the app (or the mixer) changed it");
        session.setVolume(0.64f);
        assertTrue(sut.volumeChanged(session), "PCPanel put it back");
        assertFalse(sut.volumeChanged(session), "the echo of putting it back");
    }

    /**
     * Linux does not report PCPanel's own write, so after forcing the level back the only volume seen is the one the
     * app was moved to. Moving it to that same volume again must still be forced back.
     */
    @Test
    void forcesTheSameVolumeAgainWhenPcpanelsOwnWriteIsNotReported() {
        var s = new Save();
        s.setForceVolume(true);
        sut.save = new SaveService() {
            @Override
            public Save get() {
                return s;
            }
        };
        var triggered = new int[1];
        sut.sndCtrl = ISndCtrl.noOp();
        sut.devices = new DeviceHolder() {
            @Override
            public <T extends Command> boolean hasCommandsOf(Class<T> clazz, Predicate<T> filter) {
                return clazz == CommandVolumeProcess.class;
            }

            @Override
            public <T extends Command> void triggerCommandsOf(Class<T> clazz, Function<EntryStream<DeviceAndDial, T>, EntryStream<DeviceAndDial, T>> chain, boolean initial) {
                triggered[0]++;
            }
        };
        var session = new AudioSession(null, 1234, new File("firefox"), "Firefox", null, 0.74f, false) {
            void setVolume(float v) {
                setVolumeNoTrigger(v);
            }
        };
        sut.onNewAudioSession(new AudioSessionEvent(session, EventType.ADDED));
        triggered[0] = 0;

        session.setVolume(0.33f);
        assertTrue(sut.onNewAudioSession(new AudioSessionEvent(session, EventType.CHANGED)), "moved in the mixer");
        session.setVolume(0.33f);
        assertTrue(sut.onNewAudioSession(new AudioSessionEvent(session, EventType.CHANGED)), "moved to the same volume again");
        assertEquals(2, triggered[0]);

        sut.sndCtrl = mock(ISndCtrl.class);
        when(sut.sndCtrl.isOwnVolume(session)).thenReturn(true);
        session.setVolume(0.35f);
        assertFalse(sut.onNewAudioSession(new AudioSessionEvent(session, EventType.CHANGED)), "set by a control, reported along with a mute");
        assertEquals(2, triggered[0]);
    }

    /**
     * A dial can hold one of an app's processes at a fixed level with "Run dial actions at a level" while another of
     * its actions follows the dial. When that process's session starts, the dial is replayed so it gets that level,
     * not the volume Windows shares between the app's sessions.
     */
    @Test
    void aSessionNamedInsideARunAtALevelGetsItsLevelWhenItStarts() {
        var sounds = binding("", "Discord.exe|audio");
        var atLevel = new CommandSetDialValue(100, new Commands(List.of(sounds), CommandsType.allAtOnce), false);
        var dial = List.<Command>of(binding("", "Discord.exe|renderer"), atLevel);
        var triggered = new ArrayList<Class<?>>();
        sut.save = new SaveService() {
            @Override
            public Save get() {
                return new Save();
            }
        };
        sut.devices = new DeviceHolder() {
            @Override
            public <T extends Command> boolean hasCommandsOf(Class<T> clazz, Predicate<T> filter) {
                return StreamEx.of(dial).select(clazz).anyMatch(filter);
            }

            @Override
            public <T extends Command> void triggerCommandsOf(Class<T> clazz, Function<EntryStream<DeviceAndDial, T>, EntryStream<DeviceAndDial, T>> chain, boolean initial) {
                var stream = EntryStream.of(StreamEx.of(dial).select(clazz).mapToEntry(c -> new DeviceAndDial("serial", 0)).invert().toList().stream());
                if (chain.apply(stream).count() > 0) {
                    triggered.add(clazz);
                }
            }
        };
        var appSounds = new AudioSession(null, 4321, new File("Discord.exe"), "Discord", null, 0.3f, false) {
            @Override
            public String role() {
                return "audio";
            }
        };

        assertTrue(sut.namedByRole(appSounds));
        assertTrue(sut.onNewAudioSession(new AudioSessionEvent(appSounds, EventType.ADDED)));
        assertEquals(List.of(CommandSetDialValue.class), triggered);
    }
}
