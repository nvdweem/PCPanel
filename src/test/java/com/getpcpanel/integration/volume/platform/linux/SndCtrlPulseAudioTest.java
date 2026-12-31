package com.getpcpanel.integration.volume.platform.linux;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.getpcpanel.integration.IntegrationStateChanged;
import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.platform.process.LinuxProcessHelper.ActiveWindow;
import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioEventListener.LinuxSessionChangedEvent;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.InOutput;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.PactlTimeoutException;
import com.getpcpanel.integration.volume.platform.linux.PulseAudioWrapper.PulseAudioTarget;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.NotificationOptions;
import jakarta.enterprise.util.TypeLiteral;
import jakarta.enterprise.inject.Vetoed;

class SndCtrlPulseAudioTest {
    private static final StateChangedEvent AUDIO_CHANGED = new StateChangedEvent(Source.audio);

    @CsvSource(value = {
            "0;front-left: 0 /   0% / -inf dB,   front-right: 0 /   0% / -inf dB",
            "1;mono: 65536 / 100% / 0.00 dB",
            "0.64352417;front-left: 42174 /  64% / -11.49 dB,   front-right: 42174 /  64% / -11.49 dB",
    }, delimiter = ';')
    @ParameterizedTest
    void extractVolume(float expected, String input) {
        var sut = new SndCtrlPulseAudio();

        var pa = PulseAudioTarget.builder().metas(Map.of("Volume", input)).build();
        var volume = sut.extractVolume(pa);
        assertEquals(expected, volume);
    }

    /** A regular app exposes application.name / process.binary and is matched by either. */
    @Test
    void matchesByExecutableAndName() {
        var session = session(Map.of(
                "application.process.id", "1234",
                "application.process.binary", "firefox",
                "application.name", "Firefox"));

        assertEquals("Firefox", session.title());
        assertTrue(SndCtrlPulseAudio.matches(session, "firefox"), "should match the binary name");
        assertTrue(SndCtrlPulseAudio.matches(session, "Firefox"), "should match the application name");
        assertFalse(SndCtrlPulseAudio.matches(session, "chrome"));
    }

    /** The focused window's app goes by its stream's name, or by the window's own while it has no sound. */
    @Test
    void theFocusedAppIsNamedAfterItsStream() {
        var stream = session(Map.of(
                "application.process.id", "1234",
                "application.process.binary", "spotify",
                "application.name", "Spotify"));

        var playing = SndCtrlPulseAudio.focusedApp(new ActiveWindow(1234, "MainThrd", null, "music-player", "A song"), List.of(stream));
        assertEquals("spotify", playing.app().name());
        assertTrue(playing.names().contains("music-player"));
        assertFalse(playing.names().contains("A song"), "a title is no name of the app");

        assertEquals("firefox", SndCtrlPulseAudio.focusedApp(new ActiveWindow(99, "firefox", null, "Navigator", null), List.of(stream)).app().name());
    }

    /**
     * Proton/Wine games expose their stream as {@code <game>.exe}, but the focused window's title is just the game
     * name (e.g. window "Deadlock" vs stream "deadlock.exe"). Dropping a trailing .exe on both sides lets focus
     * volume bind them, regardless of case (#96).
     */
    @Test
    void matchesProtonGameByWindowNameIgnoringExeSuffix() {
        var session = session(Map.of(
                "application.process.id", "987",
                "application.process.binary", "deadlock.exe",
                "application.name", "deadlock.exe"));

        assertTrue(SndCtrlPulseAudio.matches(session, "Deadlock"), "the window name must match the .exe stream");
        assertTrue(SndCtrlPulseAudio.matches(session, "deadlock.exe"), "the raw .exe still matches");
        assertTrue(SndCtrlPulseAudio.matches(session, "DEADLOCK"), "match is case-insensitive");
        assertFalse(SndCtrlPulseAudio.matches(session, "deadlock2"), "a different name must not match");
    }

    /**
     * Real Deadlock (Proton) data: the window's process is "MainThrd" and the stream's binary is
     * "wine64-preloader", so no name lines up - but the stream's application.process.id equals the window pid.
     * The pid path must bind it, and must do so even if the title were decorated/unmatchable (#96).
     */
    @Test
    void matchesProtonGameByPidWhenNamesDoNotLineUp() {
        var deadlock = session(Map.of(
                "application.process.id", "1158977",
                "application.process.binary", "wine64-preloader",
                "application.name", "deadlock.exe"));

        // process "MainThrd" / class "steam_app_1422450" / name "Deadlock", as captured from the focused window.
        var window = new ActiveWindow(1158977, "MainThrd", null, "steam_app_1422450", "Deadlock");
        assertTrue(SndCtrlPulseAudio.matchesWindow(deadlock, window), "the window pid must bind the stream by application.process.id");

        // Even a window whose name does not match still binds when the pid agrees (decorated-title resilience).
        var decorated = new ActiveWindow(1158977, "MainThrd", null, "steam_app_1422450", "Deadlock - Main Menu");
        assertTrue(SndCtrlPulseAudio.matchesWindow(deadlock, decorated), "pid match is independent of the window title");

        // A different window (different pid, non-matching names) must not touch this stream.
        var other = new ActiveWindow(4242, "firefox", null, "firefox_firefox", "Some Page - Firefox");
        assertFalse(SndCtrlPulseAudio.matchesWindow(deadlock, other), "an unrelated window must not match");
    }

    /** Both pids must be real: a metadata-sparse stream (pid -1) must not match a window via a sentinel pid. */
    @Test
    void pidMatchRequiresRealPids() {
        var sparse = session(Map.of("media.name", "audio-src")); // no application.process.id -> pid -1
        var window = new ActiveWindow(-1, null, null, null, null);

        assertFalse(SndCtrlPulseAudio.matchesWindow(sparse, window), "sentinel pids (-1) must never collide");
    }

    /** A blank-once-normalized query (e.g. ".exe") must not match a metadata-sparse stream whose names are also blank. */
    @Test
    void emptyAfterStrippingExeNeverMatches() {
        var sparse = session(Map.of("media.name", "audio-src"));

        assertFalse(SndCtrlPulseAudio.matches(sparse, ".exe"), "an empty normalized query must not match a blank executable");
    }

    /** Spotify Flatpak >= 1.2.86 exposes only media.name + portal app id; it must stay targetable (#92). */
    @Test
    void matchesSpotifyByPortalAppIdWhenProcessMetadataMissing() {
        var session = session(Map.of(
                "media.name", "audio-src",
                "pipewire.access.portal.app_id", "com.spotify.Client"));

        assertEquals("com.spotify.Client", session.portalAppId());
        assertEquals("com.spotify.Client", session.title(), "portal app id should be the fallback title");
        assertTrue(SndCtrlPulseAudio.matches(session, "com.spotify.Client"), "should match the portal app id");
        assertTrue(SndCtrlPulseAudio.matches(session, "COM.SPOTIFY.CLIENT"), "match is case-insensitive");
        assertFalse(SndCtrlPulseAudio.matches(session, ""), "blank query never matches");
    }

    /**
     * A stream that exposes both an application.name and a portal app id keeps the app name as its title, so the
     * portal id is a match key in its own right rather than a by-product of the title fallback.
     */
    @Test
    void matchesPortalAppIdAlongsideApplicationName() {
        var session = session(Map.of(
                "application.name", "Spotify",
                "media.name", "audio-src",
                "pipewire.access.portal.app_id", "com.spotify.Client"));

        assertEquals("Spotify", session.title(), "the application name wins the title");
        assertTrue(SndCtrlPulseAudio.matches(session, "Spotify"), "should match the application name");
        assertTrue(SndCtrlPulseAudio.matches(session, "com.spotify.Client"), "should match the portal app id as well");
    }

    /** The app selector must show a bindable name; metadata-sparse sink-inputs fall back to title/portal id (#71). */
    @Test
    void runningAppNamePrefersExecutableThenTitle() {
        var firefox = session(Map.of("application.process.binary", "firefox", "application.name", "Firefox"));
        assertEquals("firefox", SndCtrlPulseAudio.runningAppName(firefox), "uses the executable name when present");

        var spotify = session(Map.of("media.name", "audio-src", "pipewire.access.portal.app_id", "com.spotify.Client"));
        assertEquals("com.spotify.Client", SndCtrlPulseAudio.runningAppName(spotify),
                "falls back to a non-blank, bindable name when no executable is exposed");
        assertTrue(SndCtrlPulseAudio.matches(spotify, SndCtrlPulseAudio.runningAppName(spotify)),
                "the selector name must be something matches() accepts, so binding works");

        var mediaOnly = session(Map.of("media.name", "Discord"));
        assertEquals("Discord", SndCtrlPulseAudio.runningAppName(mediaOnly), "uses media.name when that is all there is");
    }

    /**
     * A refresh whose pactl list times out (a wedged audio server) keeps the last known devices and sessions:
     * clearing them would report every stream as removed and back, and the knobs would lose their targets.
     */
    @Test
    void refreshKeepsTheKnownStateWhenPactlTimesOut() {
        var fired = new ArrayList<Object>();
        var cmd = new StubWrapper();
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(fired);

        cmd.sessions = List.of(PulseAudioTarget.builder().index(7).type(InOutput.session)
                                               .properties(Map.of("application.name", "Firefox")).metas(Map.of()).build());
        cmd.devices = List.of(PulseAudioTarget.builder().index(1).type(InOutput.output)
                                              .properties(Map.of()).metas(Map.of("Name", "speakers", "Description", "Speakers")).build());
        sut.initSessions(null);
        sut.initDevices(null);
        var eventsBefore = fired.size();

        cmd.timeOut = true;
        assertDoesNotThrow(() -> sut.initSessions(null));
        assertDoesNotThrow(() -> sut.initDevices(null));

        assertEquals(1, sut.getAllSessions().size(), "the known session must survive a timed-out refresh");
        assertEquals(1, sut.devices().size(), "the known device must survive a timed-out refresh");
        assertEquals(eventsBefore, fired.size(), "a timed-out refresh must not report sessions as removed/added");
    }

    /**
     * Firefox keeps paused streams next to the one that plays. The list is read again for every stream's event, so a
     * change can be seen first while reading it for another stream, or for a refresh; the stream's own event then finds
     * nothing new.
     */
    @ParameterizedTest
    @CsvSource(value = {"1", "2", "none"}, nullValues = "none")
    void aChangeIsReportedWhicheverStreamTheListWasReadFor(Integer readFor) {
        var fired = new ArrayList<Object>();
        var cmd = new StubWrapper();
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(fired);
        cmd.sessions = List.of(stream(1, 20), stream(2, 20));
        sut.initSessions(null);
        fired.clear();

        cmd.sessions = List.of(stream(1, 20), stream(2, 100));
        sut.initSessions(new LinuxSessionChangedEvent(readFor));
        sut.initSessions(new LinuxSessionChangedEvent(2));

        assertEquals(1, fired.size(), "reported once: " + fired);
        var event = assertInstanceOf(AudioSessionEvent.class, fired.getFirst());
        assertEquals(EventType.CHANGED, event.eventType());
        assertEquals(1f, event.session().volume());
    }

    private static PulseAudioTarget stream(int index, int percent) {
        return PulseAudioTarget.builder().index(index).type(InOutput.session)
                               .properties(Map.of("application.name", "Firefox", "application.process.id", "12"))
                               .metas(Map.of("Volume", "mono: " + 65536 * percent / 100 + " / " + percent + "% / 0.00 dB")).build();
    }

    /** Sources are inputs and sinks outputs, so the recording pickers (the input device list) show the sources. */
    @Test
    void sourcesAreInputsAndSinksAreOutputs() {
        var sut = withDevices(device(1, InOutput.output, "speakers", false), device(2, InOutput.input, "mic", false));

        var speakers = sut.getDevice("speakers");
        var mic = sut.getDevice(SndCtrlPulseAudio.INPUT_PREFIX + "mic");
        assertTrue(speakers.isOutput());
        assertFalse(speakers.isInput());
        assertTrue(mic.isInput());
        assertFalse(mic.isOutput());
    }

    @Test
    void reportsTheDefaultOutputAndInput() {
        var sut = withDevices(
                device(1, InOutput.output, "speakers", false), device(2, InOutput.output, "headset", true),
                device(3, InOutput.input, "mic", true), device(4, InOutput.input, "headset.monitor", false));

        assertEquals("headset", sut.defaultPlayer());
        assertEquals(SndCtrlPulseAudio.INPUT_PREFIX + "mic", sut.defaultRecorder());
    }

    /**
     * Cycling the default device asks for the current default before every step, so a change the app itself made
     * must be visible at once, not only after pactl subscribe reports it.
     */
    @Test
    void aDefaultChangeIsVisibleAtOnce() {
        var cmd = new StubWrapper();
        cmd.devices = List.of(device(1, InOutput.output, "speakers", true), device(2, InOutput.output, "headset", false));
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(new ArrayList<>());
        sut.initDevices(null);

        sut.setDefaultDevice("headset");

        assertEquals("headset", sut.defaultPlayer());
    }

    /** A new default and a device that came or went have no event of their own, yet templates name them. */
    @Test
    void aChangedDefaultOrDeviceListIsTold() {
        var fired = new ArrayList<Object>();
        var cmd = new StubWrapper();
        cmd.devices = List.of(device(1, InOutput.output, "speakers", true), device(2, InOutput.output, "headset", false));
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(fired);
        sut.initDevices(null);
        sut.initDevices(null);
        assertEquals(List.of(), fired, "nothing changed since the first read");

        cmd.setDefaultDevice(true, 2);
        sut.initDevices(null);
        assertEquals(List.of(AUDIO_CHANGED), fired);

        cmd.devices = List.of(device(2, InOutput.output, "headset", true));
        sut.initDevices(null);
        assertEquals(List.of(AUDIO_CHANGED, AUDIO_CHANGED), fired);
    }

    @Test
    void aVolumeWeWriteOurselvesIsToldOnce() {
        var fired = new ArrayList<Object>();
        var cmd = new StubWrapper();
        cmd.sessions = List.of(stream("0"));
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(fired);
        sut.initSessions(null);
        fired.clear();

        sut.setProcessVolume("Firefox", null, 0.5f);
        sut.setProcessVolume("Firefox", null, 0.5f);

        assertEquals(List.of(AUDIO_CHANGED), fired);
    }

    /** "default" is the output that is the default one now, not an output of that name. */
    @Test
    void theDefaultOutputOnlyTakesTheStreamsOnIt() {
        var cmd = new StubWrapper();
        cmd.devices = List.of(device(1, InOutput.output, "speakers", true), device(2, InOutput.output, "headset", false));
        cmd.sessions = List.of(streamOn(7, 1), streamOn(8, 2));
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(new ArrayList<>());
        sut.initDevices(null);
        sut.initSessions(null);

        sut.setProcessVolume("Firefox", ISndCtrl.DEFAULT_OUTPUT, 0.5f);

        assertEquals(List.of(7), cmd.written);
    }

    private static PulseAudioTarget streamOn(int index, int sink) {
        return PulseAudioTarget.builder().index(index).type(InOutput.session).properties(Map.of("application.name", "Firefox"))
                               .metas(Map.of("Volume", "mono: 0 / 0% / 0 dB", "Mute", "no", "Sink", String.valueOf(sink))).build();
    }

    @Test
    void aStreamThatReadsDifferentlyIsToldOnce() {
        var fired = new ArrayList<Object>();
        var cmd = new StubWrapper();
        cmd.sessions = List.of(stream("0"));
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(fired);
        sut.initSessions(null);
        fired.clear();
        sut.initSessions(null);
        assertEquals(List.of(), fired);

        cmd.sessions = List.of(stream("65536"));
        sut.initSessions(null);
        assertEquals(List.of(Source.audio), fired.stream().map(e -> ((IntegrationStateChanged) e).source()).toList());
    }

    private static PulseAudioTarget stream(String volume) {
        return PulseAudioTarget.builder().index(7).type(InOutput.session).properties(Map.of("application.name", "Firefox"))
                               .metas(Map.of("Volume", "mono: " + volume + " / 0% / 0 dB", "Mute", "no")).build();
    }

    private static SndCtrlPulseAudio withDevices(PulseAudioTarget... devices) {
        var cmd = new StubWrapper();
        cmd.devices = List.of(devices);
        var sut = new SndCtrlPulseAudio();
        sut.cmd = cmd;
        sut.eventBus = new RecordingEventBus(new ArrayList<>());
        sut.initDevices(null);
        return sut;
    }

    private static PulseAudioTarget device(int index, InOutput type, String name, boolean isDefault) {
        return PulseAudioTarget.builder().index(index).type(type).isDefault(isDefault)
                               .properties(Map.of()).metas(Map.of("Name", name, "Description", name)).build();
    }

    @Vetoed
    private static final class StubWrapper extends PulseAudioWrapper {
        private List<PulseAudioTarget> sessions = List.of();
        private List<PulseAudioTarget> devices = List.of();
        private final List<Integer> written = new ArrayList<>();
        private boolean timeOut;

        @Override
        public void setSessionVolume(int index, float volume) {
            written.add(index);
        }

        /** Like the server: the chosen device of that kind becomes the default. */
        @Override
        public void setDefaultDevice(boolean output, int index) {
            var type = output ? InOutput.output : InOutput.input;
            devices = devices.stream()
                             .map(d -> d.type() == type ? d.toBuilder().isDefault(d.index() == index).build() : d)
                             .toList();
        }

        @Override
        public List<PulseAudioTarget> getSessions() {
            if (timeOut) {
                throw new PactlTimeoutException("pactl list sink-inputs did not finish");
            }
            return sessions;
        }

        @Override
        public List<PulseAudioTarget> devices() {
            if (timeOut) {
                throw new PactlTimeoutException("pactl list sinks did not finish");
            }
            return devices;
        }
    }

    record RecordingEventBus(List<Object> fired) implements Event<Object> {
        @Override
        public void fire(Object event) {
            fired.add(event);
        }

        @Override
        public <U> CompletionStage<U> fireAsync(U event) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <U> CompletionStage<U> fireAsync(U event, NotificationOptions options) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Event<Object> select(Annotation... qualifiers) {
            return this;
        }

        @Override
        public <U> Event<U> select(Class<U> subtype, Annotation... qualifiers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <U> Event<U> select(TypeLiteral<U> subtype, Annotation... qualifiers) {
            throw new UnsupportedOperationException();
        }
    }

    private static PulseAudioAudioSession session(Map<String, String> properties) {
        var pa = PulseAudioTarget.builder().properties(properties).metas(Map.of()).build();
        return new SndCtrlPulseAudio().toSession(pa);
    }
}
