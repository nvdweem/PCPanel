package com.getpcpanel.device.feedback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.discord.DiscordChangedEvent;
import com.getpcpanel.integration.discord.DiscordSpeakingEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.sleepdetection.PanelsDarkEvent;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.util.concurrent.VirtualScheduler;

/** When {@link FeedbackService} brings the devices up to date, on a clock only the test moves. */
class FeedbackRefreshTest {
    private static final String SERIAL = "midi:x";
    private static final int STRIP = 1;
    private static final int TIME = 2;
    private static final int METER = 3;
    /** Far enough into a second that the first tick is not due during a test of the throttle. */
    private static final long START = LocalDateTime.of(2026, 3, 4, 13, 59, 57, 10_000_000).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

    private VirtualScheduler time;
    private Profile profile;
    private RecordingOutputs outputs;
    private List<FeedbackOutputs> present;
    private String state;
    private TestService service;

    @BeforeEach
    void setUp() {
        time = new VirtualScheduler();
        profile = new Profile("p", () -> LightingConfig.createAllColor("#000000"));
        profile.getOutputData().put(STRIP, new OutputSetting("{{ x }}", null));
        outputs = new RecordingOutputs();
        present = List.of(outputs);
        state = "0";
        service = new TestService();
        service.startTicking();
    }

    private void changed(String to) {
        state = to;
        service.onStateChanged(new StateChangedEvent(Source.homeAssistant));
        time.advanceMillis(0);
    }

    @Test
    void aChangeShowsAtOnce() {
        changed("1");

        assertEquals(List.of("1"), outputs.strip);
    }

    @Test
    void aBurstShowsItsFirstAndLastValue() {
        for (var i = 1; i <= 5; i++) {
            changed(String.valueOf(i));
        }
        assertEquals(List.of("1"), outputs.strip);

        time.advanceMillis(FeedbackService.THROTTLE_MILLIS);
        assertEquals(List.of("1", "5"), outputs.strip);
        time.advanceMillis(FeedbackService.THROTTLE_MILLIS * 4);
        assertEquals(2, outputs.strip.size(), "nothing is left to do");
    }

    @Test
    void aStreamOfChangesKeepsShowingAndItsLastValueLands() {
        for (var i = 1; i <= 80; i++) {
            changed(String.valueOf(i));
            time.advanceMillis(10);
        }
        assertTrue(outputs.strip.size() >= 15, "it does not wait for the changes to end: " + outputs.strip);

        time.advanceMillis(FeedbackService.THROTTLE_MILLIS);
        assertEquals("80", outputs.strip.getLast());
        assertTrue(outputs.strip.size() <= 18, "at most one refresh in 50 ms: " + outputs.strip.size());
    }

    @Test
    void theSenderOfAChangeNeverRendersOrWrites() {
        state = "1";
        service.onStateChanged(new DiscordChangedEvent());

        assertEquals(List.of(), outputs.strip, "that is for the feedback thread");
    }

    @Test
    void withoutADeviceThatShowsAnythingNothingIsQueued() {
        present = List.of();
        changed("1");
        present = List.of(outputs);
        changed("2");

        assertEquals(List.of("2"), outputs.strip);
    }

    @Test
    void aChangeBeforeTheFirstDeviceDoesNotBlockLaterOnes() {
        service = new TestService(); // not started yet
        changed("1");
        service.startTicking();
        changed("2");

        assertEquals(List.of("2"), outputs.strip);
    }

    @Test
    void aTurnedControlRefreshesAndDoesSoAgainOnceLeftAlone() {
        for (var i = 0; i < 5; i++) {
            state = "turn" + i;
            service.onKnobRotate(new KnobRotateEvent(SERIAL, 0, i, false, null));
            time.advanceMillis(100);
        }
        assertEquals(List.of("turn0", "turn1", "turn2", "turn3", "turn4"), outputs.strip);

        time.advanceMillis(FeedbackService.SETTLE_MILLIS - 101);
        assertEquals(5, outputs.strip.size());
        time.advanceMillis(2);
        assertEquals(6, outputs.strip.size(), "the device took no fader position while it moved");
    }

    @Test
    void aControlNoLongerMovedRefreshesOnceMore() {
        service.onKnobRotate(new KnobRotateEvent(SERIAL, 0, 5, false, null));
        time.advanceMillis(FeedbackService.SETTLE_MILLIS + 1);
        var settled = outputs.strip.size();

        time.advanceMillis(MovedControls.MOVED_MS - FeedbackService.SETTLE_MILLIS + 1);
        assertTrue(outputs.strip.size() > settled, "panel.….moved is no now");
    }

    @Test
    void someoneTalkingRefreshes() {
        state = "talking";
        service.onStateChanged(new DiscordSpeakingEvent());
        time.advanceMillis(0);

        assertEquals(List.of("talking"), outputs.strip);
    }

    @Test
    void aControlOfAnotherDeviceRefreshesNothing() {
        service.onKnobRotate(new KnobRotateEvent("pcpanel", 0, 5, false, null));
        time.advanceMillis(500);

        assertEquals(List.of(), outputs.strip);
    }

    @Test
    void aReleasedTouchSensorRefreshesAgainOnceSettled() {
        service.onButton(new ButtonPressEvent(SERIAL, 9, false));
        assertEquals(1, outputs.strip.size());

        time.advanceMillis(FeedbackService.SETTLE_MILLIS + 1);
        assertEquals(2, outputs.strip.size());
    }

    @Test
    void theClockShowsEverySecondRightAfterItChanges() {
        time.advanceMillis(4_000);

        assertEquals(List.of(" 135958   ", " 135959   ", " 140000   ", " 140001   "), outputs.times.stream().map(Shown::value).toList());
        for (var shown : outputs.times) {
            assertTrue(shown.atMillis() % 1_000 <= 20, "late by " + shown.atMillis() % 1_000 + " ms");
        }
    }

    /** The timer and the time of day never run exactly alike; without setting the tick anew it would drift past a second. */
    @Test
    void theClockSkipsNoSecondWhileTheTimerRunsFastOrSlow() {
        for (var pace : new double[] { 0.997, 1.004 }) {
            outputs.times.clear();
            service.wallClock = () -> START + (long) (TimeUnit.NANOSECONDS.toMillis(time.now()) * pace);
            time.advanceMillis(600_000);

            assertTrue(outputs.times.size() >= 597, "only " + outputs.times.size() + " seconds shown");
            for (var i = 1; i < outputs.times.size(); i++) {
                assertEquals(second(outputs.times.get(i - 1)) + 1, second(outputs.times.get(i)));
            }
        }
    }

    private static long second(Shown shown) {
        return Math.floorDiv(shown.atMillis(), 1_000L);
    }

    @Test
    void whatNoEventToldShowsWithinASecond() {
        state = "silent";
        time.advanceMillis(1_010);

        assertEquals(List.of("silent"), outputs.strip);
    }

    @Test
    void aMeterAboveZeroIsToldItsLevelAgainWithoutRendering() {
        var setting = new OutputSetting();
        setting.setLevel(OutputSetting.LevelSource.value);
        setting.setLevelValue("{{ y }}");
        profile.getOutputData().put(METER, setting);
        changed("100");
        var renders = service.renders;

        time.advanceMillis(500);
        assertEquals(List.of(255, 255, 255, 255, 255, 255), outputs.meters);
        assertEquals(renders, service.renders);

        changed("0");
        time.advanceMillis(400);
        assertEquals(7, outputs.meters.size(), "silence is told once");
        assertEquals(0, outputs.meters.getLast());
    }

    @Test
    void aMeterIsLeftAloneOnceThePanelsAreDark() {
        var setting = new OutputSetting();
        setting.setLevel(OutputSetting.LevelSource.value);
        setting.setLevelValue("{{ y }}");
        profile.getOutputData().put(METER, setting);
        changed("100");
        service.onPanelsDark(new PanelsDarkEvent(true, true));
        time.advanceMillis(500);

        assertEquals(1, outputs.meters.size());
    }

    /** On the real thread: closing down blanks the device and doesn't wait for the next tick. */
    @Test
    void shutdownDropsWhatWasForLaterButStillBlanks() throws InterruptedException {
        var blanked = new CountDownLatch(1);
        outputs.onBlank = blanked::countDown;
        var real = new TestService() {
            private ScheduledExecutorService executor;

            @Override
            protected ScheduledExecutorService newTicker() {
                executor = newRealTicker();
                return executor;
            }
        };
        real.wallClock = () -> 0; // the next tick is a whole second away
        real.startTicking();
        real.executor.schedule(() -> { }, 1, TimeUnit.HOURS);

        real.onShutdown(null);

        assertTrue(blanked.await(30, TimeUnit.SECONDS));
        assertTrue(real.executor.awaitTermination(30, TimeUnit.SECONDS), "the task an hour away is dropped");
    }

    private record Shown(String value, long atMillis) {
    }

    private class TestService extends FeedbackService {
        private int renders;

        TestService() {
            baseLayer = new BaseLayerService();
            muteResolvers = List.of();
            followingChanged = e -> { };
            nanoTime = time::now;
            wallClock = () -> START + TimeUnit.NANOSECONDS.toMillis(time.now());
        }

        ScheduledExecutorService newRealTicker() {
            return super.newTicker();
        }

        @Override protected ScheduledExecutorService newTicker() { return time; }
        @Override protected List<FeedbackOutputs> outputDevices() { return present; }
        @Override protected Optional<Profile> profileOf(String serial) { return Optional.of(profile); }

        @Override
        protected String render(String template, TemplateScope scope) {
            renders++;
            return state;
        }
    }

    private final class RecordingOutputs implements FeedbackOutputs {
        private final List<String> strip = new ArrayList<>();
        private final List<Shown> times = new ArrayList<>();
        private final List<Integer> meters = new ArrayList<>();
        private Runnable onBlank = () -> { };

        @Override public String serial() { return SERIAL; }

        @Override
        public List<Output> outputs() {
            return List.of(new Output(STRIP, "strip", ControlKind.display, Kind.text),
                    new Output(TIME, "time", ControlKind.segmentDisplay, Kind.text),
                    new Output(METER, "meter", ControlKind.meter, Kind.meter));
        }

        @Override
        public void writeText(int index, String text) {
            if (index == STRIP) {
                strip.add(text);
            } else if (times.isEmpty() || !times.getLast().value().equals(text)) { // as a device, which sends only what changed
                times.add(new Shown(text, service.wallClock.getAsLong()));
            }
        }

        @Override public void writeLevel(int index, int value) { }
        @Override public void showLevel(int index, int value) { }
        @Override public void seedLevel(int index, int value) { }
        @Override public void writeLight(int index, LightState state) { }
        @Override public void showMeter(int index, int value) { meters.add(value); }
        @Override public void blank() { onBlank.run(); }
    }
}
