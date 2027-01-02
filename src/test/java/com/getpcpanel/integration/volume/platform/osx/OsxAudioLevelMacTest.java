package com.getpcpanel.integration.volume.platform.osx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import com.getpcpanel.integration.volume.platform.AudioLevelMeter.Levels;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.platform.process.OsxProcessHelper;
import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.event.Event;

/**
 * The meters, the visualizer's capture and what has sound, against an app that plays a tone. Needs an output and the System
 * Audio Recording consent for whatever started the tests, so it has a switch of its own: {@code -Dpcpanel.macaudiotest=true}
 * (the {@code macOS audio tests} workflow, which gives the consent).
 */
@Isolated
@EnabledOnOs(OS.MAC)
@EnabledIfSystemProperty(named = "pcpanel.macaudiotest", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OsxAudioLevelMacTest {
    private static final List<String> PLAYER = List.of(MacPlayer.NAME);
    private static final long SOON_MS = 10_000;

    @TempDir static Path folder;
    private MacPlayer player;
    private SndCtrlOsx sndCtrl;
    private OsxProcessTapService taps;
    private OsxAudioLevelMeter meter;
    private OsxLoopbackCapture capture;
    private final OsxPlaybackGate gate = new OsxPlaybackGate();

    @BeforeAll
    @SuppressWarnings("unchecked")
    void start() throws Exception {
        var wrapper = new CoreAudioWrapper();
        wrapper.init();
        var processHelper = new OsxProcessHelper(new ProcessHelper());
        taps = new OsxProcessTapService(wrapper);
        sndCtrl = new SndCtrlOsx(wrapper, processHelper, taps, mock(Event.class));
        sndCtrl.init();
        var playing = new OsxPlaying(wrapper, sndCtrl, taps, processHelper);
        var recorder = new CoreAudioRecorder(wrapper);
        meter = new OsxAudioLevelMeter(playing, recorder);
        capture = new OsxLoopbackCapture(playing, sndCtrl, recorder);
        gate.playing = playing;
        gate.sndCtrl = sndCtrl;
        player = new MacPlayer(folder);
    }

    @AfterAll
    void stop() throws Exception {
        capture.stop();
        meter.stop();
        taps.destroy();
        sndCtrl.destroy();
        if (player != null) {
            player.close();
        }
    }

    @Test
    @Order(1)
    @DisplayName("nothing plays")
    void quiet() throws Exception {
        for (var i = 0; i < 20; i++) {
            assertEquals(0, meter.sample().defaultOutput());
            Thread.sleep(50);
        }
        assertEquals(List.of(), meter.recorded());
        assertFalse(gate.check().any(List.of()) || gate.check().output(null));
    }

    @Test
    @Order(2)
    @DisplayName("an app that plays is metered by name, as the app in front and on its output")
    void playing() throws Exception {
        player.play();
        until("something plays", () -> gate.check().any(List.of()));
        until("the player plays", () -> gate.check().any(PLAYER));
        assertEquals(sndCtrl.defaultPlayer(), gate.check().device(PLAYER));
        assertTrue(gate.check().output(null));
        assertFalse(gate.check().any(List.of("Finder")));

        awaitLevel("the app", MacPlayer.PEAK, l -> l.apps().named(PLAYER));
        awaitLevel("the output", MacPlayer.PEAK, Levels::defaultOutput);
        awaitLevel("the app in front", MacPlayer.PEAK, l -> l.apps().focused());
        assertEquals(0, meter.sample().apps().named(List.of("Finder")));
    }

    @Test
    @Order(3)
    @DisplayName("the capture brings the tone at its loudness, without gaps")
    void captures() throws Exception {
        assertTrue(capture.start(null, false));
        var samples = new float[capture.sampleRate()];
        Thread.sleep(500);
        capture.read(samples);
        var read = 0;
        var peak = 0f;
        var started = System.nanoTime();
        for (var i = 0; i < 40; i++) {
            Thread.sleep(50);
            var n = capture.read(samples);
            assertTrue(n >= 0, "the capture broke");
            read += n;
            for (var s = 0; s < n; s++) {
                peak = Math.max(peak, Math.abs(samples[s]));
            }
        }
        var rate = read / ((System.nanoTime() - started) / 1e9);
        System.out.printf("Capture: %d Hz, %.0f samples a second, peak %.3f%n", capture.sampleRate(), rate, peak);
        assertEquals(MacPlayer.PEAK, peak, 0.1);
        assertEquals(1, rate / capture.sampleRate(), 0.1);
    }

    @Test
    @Order(4)
    @DisplayName("an app PCPanel turns down is quieter on its output, and the capture follows")
    void turnedDown() throws Exception {
        sndCtrl.setProcessVolume(MacPlayer.NAME, null, 0.1f);
        assertFalse(taps.replayed().isEmpty(), "PCPanel doesn't play the app itself");
        awaitLevel("the output", MacPlayer.PEAK / 10, Levels::defaultOutput);
        until("the capture says what it records changed", () -> capture.read(new float[capture.sampleRate()]) == -1);

        sndCtrl.muteProcesses(Set.copyOf(PLAYER), MuteType.mute);
        awaitLevel("the output", 0, Levels::defaultOutput);
        assertFalse(gate.check().any(PLAYER), "a muted app has sound");

        sndCtrl.muteProcesses(Set.copyOf(PLAYER), MuteType.unmute);
        sndCtrl.setProcessVolume(MacPlayer.NAME, null, 1);
        assertEquals(Set.of(), taps.replayed());
        awaitLevel("the output", MacPlayer.PEAK, Levels::defaultOutput);
    }

    @Test
    @Order(5)
    @DisplayName("the microphone opens")
    void microphone() {
        assertTrue(gate.check().input(null));
        assertTrue(capture.start(null, true));
        capture.stop();
    }

    @Test
    @Order(6)
    @DisplayName("once the app is gone nothing is recorded any more")
    void gone() throws Exception {
        player.quit();
        until("nothing plays", () -> !gate.check().any(List.of()));
        until("no recording is left", () -> {
            meter.sample().defaultOutput();
            return meter.recorded().isEmpty();
        });
    }

    private interface Level {
        float of(Levels levels);
    }

    /** Waits for four samples in a row at {@code level}. */
    private void awaitLevel(String what, float level, Level of) throws Exception {
        var seen = new float[4];
        var deadline = System.nanoTime() + SOON_MS * 1_000_000;
        for (var i = 0; ; i++) {
            seen[i % 4] = of.of(meter.sample());
            var right = 0;
            for (var s : seen) {
                right += Math.abs(s - level) <= 0.02 + level * 0.2 ? 1 : 0;
            }
            if (i >= 3 && right == 4) {
                return;
            }
            assertTrue(System.nanoTime() < deadline, what + " should be at " + level + " but is at " + List.of(seen[0], seen[1], seen[2], seen[3]));
            Thread.sleep(50);
        }
    }

    private static void until(String what, Callable<Boolean> check) throws Exception {
        var deadline = System.nanoTime() + SOON_MS * 1_000_000;
        while (!check.call()) {
            assertTrue(System.nanoTime() < deadline, "It did not happen that " + what);
            Thread.sleep(100);
        }
    }
}
