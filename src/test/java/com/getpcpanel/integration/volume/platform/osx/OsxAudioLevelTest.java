package com.getpcpanel.integration.volume.platform.osx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.AudioProcess;
import com.getpcpanel.integration.volume.platform.osx.CoreAudioWrapper.CoreAudioDevice;
import com.getpcpanel.integration.volume.platform.osx.OsxRecorder.Source;
import com.getpcpanel.platform.process.OsxProcessHelper.FrontmostApp;
import com.getpcpanel.platform.process.OsxProcessHelper.RunningApp;
import com.getpcpanel.util.concurrent.AskedReader;

@DisplayName("What plays on a Mac: the meters, the visualizer's capture and what has sound")
class OsxAudioLevelTest {
    private static final int SPEAKERS = 48;
    private static final int MIC = 50;
    private static final int MUSIC = 100;
    private static final int MUSIC_HELPER = 101;
    private static final int GAME = 200;

    private CoreAudioWrapper wrapper;
    private SndCtrlOsx sndCtrl;
    private OsxProcessTapService taps;
    private FakeRecorder recorder;
    private OsxPlaying playing;
    private OsxAudioLevelMeter meter;
    private long now;

    private static final class FakeRecorder implements OsxRecorder {
        final List<FakeRecording> open = new ArrayList<>();
        int starts;
        boolean refuses;

        @Override
        public Recording start(Source source, Samples samples) {
            starts++;
            if (refuses) {
                throw new ProcessTap.TapCreationException("refused", 1);
            }
            var recording = new FakeRecording(this, source, samples);
            open.add(recording);
            return recording;
        }

        void hear(float... samples) {
            open.forEach(r -> r.samples.accept(samples, samples.length / 2, 2));
        }

        Source only() {
            assertEquals(1, open.size());
            return open.getFirst().source;
        }
    }

    private static final class FakeRecording implements OsxRecorder.Recording {
        private final FakeRecorder owner;
        private final Source source;
        private final OsxRecorder.Samples samples;
        private boolean alive = true;

        FakeRecording(FakeRecorder owner, Source source, OsxRecorder.Samples samples) {
            this.owner = owner;
            this.source = source;
            this.samples = samples;
        }

        @Override
        public int sampleRate() {
            return 44_100;
        }

        @Override
        public boolean alive() {
            return alive;
        }

        @Override
        public void close() {
            owner.open.remove(this);
        }
    }

    private static <T> AskedReader<T> always(T value) {
        return new AskedReader<>("test", 1, value, () -> value) {
            @Override
            public T get() {
                return value;
            }
        };
    }

    @BeforeEach
    void setUp() {
        wrapper = mock(CoreAudioWrapper.class);
        sndCtrl = mock(SndCtrlOsx.class);
        taps = mock(OsxProcessTapService.class);
        recorder = new FakeRecorder();
        now = 100_000;
        when(sndCtrl.defaultPlayer()).thenReturn("speakers");
        when(sndCtrl.defaultRecorder()).thenReturn("mic:input");
        when(sndCtrl.getDevice("speakers")).thenReturn(new OsxAudioDevice(null, new CoreAudioDevice(SPEAKERS, "speakers", "Speakers", true, 1, false, true)));
        when(sndCtrl.getDevice("other")).thenReturn(new OsxAudioDevice(null, new CoreAudioDevice(SPEAKERS + 1, "other", "Other", true, 1, false, false)));
        when(sndCtrl.getDevice("mic:input")).thenReturn(new OsxAudioDevice(null, new CoreAudioDevice(MIC, "mic:input", "Mic", false, 1, false, true)));
        when(wrapper.deviceUid(SPEAKERS)).thenReturn("speakers");
        when(taps.replayed()).thenReturn(Set.of());
        playing(true, false);
        playing = new OsxPlaying(wrapper, sndCtrl, taps, always(List.of(
                new RunningApp(10, "Music", "/Applications/Music.app/Contents/MacOS/Music", "Foreground", Set.of(11)),
                new RunningApp(20, "Game", "/Applications/Game.app/Contents/MacOS/Game", "Foreground"))),
                always(Optional.of(new FrontmostApp(20, "Game", "/Applications/Game.app/Contents/MacOS/Game"))));
        meter = new OsxAudioLevelMeter(playing, recorder, true, () -> now);
    }

    /** Music plays through its helper. */
    private void playing(boolean music, boolean game) {
        when(wrapper.audioProcesses()).thenReturn(List.of(
                new AudioProcess(MUSIC, 10, false, Set.of()),
                new AudioProcess(MUSIC_HELPER, 11, music, music ? Set.of(SPEAKERS) : Set.of()),
                new AudioProcess(GAME, 20, game, game ? Set.of(SPEAKERS) : Set.of())));
    }

    @Test
    @DisplayName("an app is metered with its helpers, by the loudest sample since the last look")
    void anApp() {
        assertEquals(0, meter.sample().apps().named(List.of("Music")));
        assertEquals(new Source.Processes(Set.of(MUSIC, MUSIC_HELPER)), recorder.only());

        recorder.hear(0.1f, -0.6f, 0.2f, 0.3f);
        recorder.hear(0.2f, 0.1f);
        assertEquals(0.6f, meter.sample().apps().named(List.of("Music")));
        assertEquals(0, meter.sample().apps().named(List.of("Music")));
        assertEquals(1, recorder.starts);
    }

    @Test
    @DisplayName("nothing is recorded where nothing plays, and a recording ends some seconds after the sound")
    void onlyWhilePlaying() {
        meter.sample().apps().focused();
        assertEquals(0, recorder.starts, "the game in front is quiet");

        meter.sample().defaultOutput();
        assertEquals(1, recorder.open.size());
        playing(false, false);
        now += OsxAudioLevelMeter.LOOK_MS;
        meter.sample().defaultOutput();
        assertEquals(1, recorder.open.size(), "a pause between songs");
        now += OsxAudioLevelMeter.IDLE_MS + 1;
        meter.sample().defaultOutput();
        assertEquals(0, recorder.open.size());

        playing(false, true);
        now += OsxAudioLevelMeter.LOOK_MS;
        meter.sample().apps().focused();
        assertEquals(new Source.Processes(Set.of(GAME)), recorder.only());
    }

    @Test
    @DisplayName("a recording ends once nothing asks for it")
    void idle() {
        meter.sample().defaultOutput();
        now += OsxAudioLevelMeter.IDLE_MS + 1;
        meter.sample();
        assertEquals(0, recorder.open.size());
    }

    @Test
    @DisplayName("an output is heard with the volumes PCPanel gives apps: without the apps it plays itself")
    void anOutput() {
        meter.sample().defaultOutput();
        assertEquals(new Source.Output("speakers", Set.of()), recorder.only());

        when(taps.replayed()).thenReturn(Set.of(MUSIC_HELPER));
        now += OsxAudioLevelMeter.LOOK_MS;
        meter.sample().defaultOutput();
        assertEquals(new Source.Output("speakers", Set.of(MUSIC_HELPER)), recorder.only());

        meter.sample().device("other");
        assertEquals(1, recorder.open.size(), "nothing plays on the other output");
    }

    @Test
    @DisplayName("an input is recorded itself")
    void anInput() {
        meter.sample().device("mic:input");
        assertEquals(new Source.Input(MIC), recorder.only());
    }

    @Test
    @DisplayName("a recording that broke is started again, one that is refused only after a while")
    void startsAgain() {
        meter.sample().defaultOutput();
        recorder.open.getFirst().alive = false;
        recorder.refuses = true;
        now += OsxAudioLevelMeter.LOOK_MS;
        meter.sample().defaultOutput();
        now += OsxAudioLevelMeter.LOOK_MS;
        meter.sample().defaultOutput();
        assertEquals(2, recorder.starts);

        recorder.refuses = false;
        now += OsxAudioLevelMeter.RETRY_MS;
        meter.sample();
        meter.sample().defaultOutput();
        assertEquals(1, recorder.open.size());
    }

    @Test
    @DisplayName("what has sound: apps by name, the output they play on, and inputs that aren't muted")
    void gate() {
        var gate = new OsxPlaybackGate();
        gate.playing = playing;
        gate.sndCtrl = sndCtrl;

        var look = gate.check();
        assertTrue(look.any(List.of()) && look.any(List.of("Game", "Music")));
        assertFalse(look.any(List.of("Game")));
        assertEquals("speakers", look.device(List.of("Music")));
        assertNull(look.device(List.of("Game")));
        assertTrue(look.output(null) && look.output("speakers"));
        assertFalse(look.output("other") || look.output("gone"));
        assertTrue(look.input(null) && look.input("mic:input"));
        assertFalse(look.input("speakers"));

        when(taps.replayed()).thenReturn(Set.of(MUSIC_HELPER));
        assertTrue(gate.check().any(List.of()), "turned down");
        when(taps.isMuted(11)).thenReturn(true);
        assertFalse(gate.check().any(List.of()) || gate.check().output(null), "muted");
    }

    @Test
    @DisplayName("the visualizer gets mono at half the rate, and starts again when the volumes PCPanel gives change")
    void capture() {
        var capture = new OsxLoopbackCapture(playing, sndCtrl, recorder, true, () -> now);
        assertTrue(capture.start(null, false));
        assertEquals(22_050, capture.sampleRate());
        recorder.hear(0.2f, 0.4f, 0.4f, 0.6f, 1, 1, 0, 0);
        var into = new float[8];
        assertEquals(2, capture.read(into));
        assertArrayEquals(new float[] { 0.4f, 0.5f }, Arrays.copyOf(into, 2), 1e-6f);
        assertEquals(0, capture.read(into));

        now += OsxLoopbackCapture.CHECK_MS;
        playing(false, false);
        assertEquals(0, capture.read(into), "silence");
        playing(true, false);
        when(taps.replayed()).thenReturn(Set.of(MUSIC_HELPER));
        now += OsxLoopbackCapture.CHECK_MS;
        assertEquals(-1, capture.read(into));

        assertTrue(capture.start(null, true));
        assertEquals(new Source.Input(MIC), recorder.only());
        when(sndCtrl.defaultRecorder()).thenReturn(null);
        assertFalse(capture.start(null, true), "without a microphone");
        assertEquals(0, recorder.open.size());
    }
}
