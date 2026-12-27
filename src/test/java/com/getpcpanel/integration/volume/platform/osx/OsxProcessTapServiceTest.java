package com.getpcpanel.integration.volume.platform.osx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.enterprise.inject.Vetoed;

import com.getpcpanel.integration.volume.platform.MuteType;

/**
 * The tap bookkeeping of {@link OsxProcessTapService} against a fake CoreAudio: taps follow the default output,
 * keep their volume and mute, and recover from a tap that cannot be created. Runs on every OS.
 */
class OsxProcessTapServiceTest {
    private static final int SPEAKERS = 1;
    private static final int HEADPHONES = 2;
    private static final int MONITOR = 3;
    private static final int FIREFOX = 101;
    private static final int MUSIC = 202;

    private FakeCoreAudio coreAudio;
    private FakeTaps factory;
    private Set<Integer> alive;
    private OsxProcessTapService service;

    @BeforeEach
    void setUp() {
        coreAudio = new FakeCoreAudio();
        factory = new FakeTaps();
        alive = ConcurrentHashMap.newKeySet();
        alive.addAll(List.of(FIREFOX, MUSIC));
        service = service(Duration.ofMillis(20));
    }

    @AfterEach
    void tearDown() {
        factory.release();
        service.destroy();
    }

    private OsxProcessTapService service(Duration retryDelay) {
        return new OsxProcessTapService(coreAudio, factory, processes(), true, retryDelay);
    }

    @Test
    void neverCreatesASelfTapThroughDirectOrCoalitionVolumeAndMute() {
        var self = Math.toIntExact(ProcessHandle.current().pid());
        alive.add(self);
        service.setVolume(self, 0.3f);
        service.mute(self, MuteType.mute);
        service.setApplicationVolume(FIREFOX, List.of(self, MUSIC), 0.4f);
        service.muteApplication(FIREFOX, List.of(self, MUSIC), MuteType.mute);
        coreAudio.defaultOutput = HEADPHONES;
        assertTrue(service.migrateToDefaultOutput());

        assertTrue(factory.created.stream().noneMatch(tap -> tap.pid == self));
        assertEquals(1, factory.liveCount());
        assertTrue(factory.live(MUSIC).muted);
    }

    @Test
    void movesEveryTapToTheNewDefaultOutputKeepingVolumeAndMute() {
        service.setVolume(FIREFOX, 0.3f);
        service.setVolume(MUSIC, 0.6f);
        service.mute(MUSIC, MuteType.mute);

        coreAudio.defaultOutput = HEADPHONES;
        assertTrue(service.migrateToDefaultOutput());

        var firefox = factory.live(FIREFOX);
        assertEquals(uid(HEADPHONES), firefox.uid);
        assertEquals(0.3f, firefox.gain);
        assertFalse(firefox.muted);
        var music = factory.live(MUSIC);
        assertEquals(uid(HEADPHONES), music.uid);
        assertEquals(0.6f, music.gain);
        assertTrue(music.createdMuted, "the moved tap is muted before it renders");
        assertEquals(2, factory.liveCount(), "the taps on the speakers are closed");
    }

    @Test
    void anApplicationMuteMovesWithTheOutputAndStillTogglesAndEndsWithTheApp() {
        // FIREFOX owns the app, MUSIC plays as its helper (like Safari and its WebKit process).
        service.muteApplication(FIREFOX, List.of(FIREFOX, MUSIC), MuteType.mute);
        coreAudio.defaultOutput = HEADPHONES;
        assertTrue(service.migrateToDefaultOutput());
        assertTrue(factory.liveOn(MUSIC, HEADPHONES));
        assertTrue(factory.live(MUSIC).createdMuted);
        assertEquals(2, factory.liveCount());

        service.muteApplication(FIREFOX, List.of(FIREFOX, MUSIC), MuteType.toggle);
        assertEquals(0, factory.liveCount(), "unmuted at full volume, nothing stays tapped");

        service.muteApplication(FIREFOX, List.of(FIREFOX, MUSIC), MuteType.toggle);
        coreAudio.defaultOutput = MONITOR;
        assertTrue(service.migrateToDefaultOutput());
        alive.remove(FIREFOX);
        assertFalse(service.isMuted(MUSIC), "the moved helper's mute ends with its app");
        assertEquals(0, factory.liveCount());
    }

    @Test
    void aMutedAppIsTappedMutedFromTheStart() {
        service.mute(FIREFOX, MuteType.mute);

        var tap = factory.live(FIREFOX);
        assertTrue(tap.createdMuted, "muted before the tap renders");
        assertEquals(1f, tap.gain);
    }

    @Test
    void leavesTapsAloneWhileTheDefaultOutputStays() {
        service.setVolume(FIREFOX, 0.3f);

        assertTrue(service.migrateToDefaultOutput());

        assertEquals(1, factory.created.size());
        assertEquals(uid(SPEAKERS), factory.live(FIREFOX).uid);
    }

    @Test
    void recreatesATapThatStoppedRenderingAsSoonAsItSaysSo() {
        service.setVolume(FIREFOX, 0.3f);
        var dead = factory.live(FIREFOX);

        dead.die();

        await(() -> dead.closed && factory.liveOn(FIREFOX, SPEAKERS));
        assertEquals(0.3f, factory.live(FIREFOX).gain);
    }

    @Test
    void aMuteWhoseTapStoppedRenderingIsNotReportedAsApplied() {
        service.mute(FIREFOX, MuteType.mute);
        assertTrue(service.isMuted(FIREFOX));

        factory.live(FIREFOX).alive = false;

        assertFalse(service.isMuted(FIREFOX));
    }

    @Test
    void recreatesATapThatStoppedRenderingOnTheNextVolumeChange() {
        service.setVolume(FIREFOX, 0.3f);
        var dead = factory.live(FIREFOX);
        dead.alive = false;

        service.setVolume(FIREFOX, 0.4f);

        assertTrue(dead.closed);
        var live = factory.live(FIREFOX);
        assertEquals(uid(SPEAKERS), live.uid);
        assertEquals(0.4f, live.gain);
    }

    @Test
    void keepsTapsWhileTheDefaultOutputCannotBeRead() {
        service.setVolume(FIREFOX, 0.3f);

        coreAudio.defaultOutput = 0;

        assertFalse(service.migrateToDefaultOutput(), "not settled, so it is retried");
        assertEquals(1, factory.created.size());
        assertEquals(uid(SPEAKERS), factory.live(FIREFOX).uid);
    }

    @Test
    void movesOnceTheDefaultOutputCanBeReadAgain() {
        service.setVolume(FIREFOX, 0.3f);
        coreAudio.defaultOutput = 0;
        service.defaultOutputChanged();

        coreAudio.defaultOutput = HEADPHONES;

        await(() -> factory.liveOn(FIREFOX, HEADPHONES));
        assertEquals(0.3f, factory.live(FIREFOX).gain);
    }

    @Test
    void keepsTheOldTapWhileTheNewOutputCannotBeResolved() {
        service.setVolume(FIREFOX, 0.3f);
        coreAudio.withoutUid.add(HEADPHONES);
        coreAudio.defaultOutput = HEADPHONES;

        assertFalse(service.migrateToDefaultOutput());
        assertEquals(1, factory.created.size(), "the old tap was never closed");
        assertTrue(factory.liveOn(FIREFOX, SPEAKERS));

        service.defaultOutputChanged();
        coreAudio.withoutUid.clear();
        await(() -> factory.liveOn(FIREFOX, HEADPHONES));
    }

    @Test
    void notificationMovesTapsOffTheNotifyingThread() throws InterruptedException {
        service.setVolume(FIREFOX, 0.3f);
        factory.block();

        coreAudio.defaultOutput = HEADPHONES;
        service.defaultOutputChanged();

        assertTrue(factory.entered.await(5, TimeUnit.SECONDS), "the move started");
        assertNotEquals(Thread.currentThread(), factory.blockedThread, "the move runs on its own thread");
        factory.release();
        await(() -> factory.liveOn(FIREFOX, HEADPHONES));
        assertEquals(0.3f, factory.live(FIREFOX).gain);
    }

    @Test
    void rapidSwitchingEndsOnTheLastOutputWithoutLeakingTaps() throws InterruptedException {
        service.setVolume(FIREFOX, 0.3f);
        service.setVolume(MUSIC, 0.6f);
        factory.block();

        coreAudio.defaultOutput = HEADPHONES;
        service.defaultOutputChanged();
        assertTrue(factory.entered.await(5, TimeUnit.SECONDS), "the first move started");
        for (var output : List.of(MONITOR, SPEAKERS, HEADPHONES, MONITOR)) {
            coreAudio.defaultOutput = output;
            service.defaultOutputChanged();
        }
        factory.release();

        await(() -> factory.liveOn(FIREFOX, MONITOR) && factory.liveOn(MUSIC, MONITOR));
        assertEquals(2, factory.liveCount(), "one tap per app, every other one closed");
        // Initial taps, the move in progress (up to both apps) and a single follow-up for all changes queued meanwhile.
        assertTrue(factory.created.size() <= 6, "changes during a move are coalesced, created " + factory.created.size());
    }

    @Test
    void aTapThatCannotBeMovedStaysOnItsPreviousOutputUntilARetryMovesIt() {
        service.setVolume(MUSIC, 0.6f);
        service.mute(MUSIC, MuteType.mute);
        factory.failingUids.add(uid(HEADPHONES));

        coreAudio.defaultOutput = HEADPHONES;
        assertFalse(service.migrateToDefaultOutput());
        var kept = factory.live(MUSIC);
        assertEquals(uid(SPEAKERS), kept.uid, "back on the previous output");
        assertEquals(0.6f, kept.gain);
        assertTrue(kept.createdMuted, "still muted, never untapped for longer than the move");

        service.defaultOutputChanged();
        factory.failingUids.clear();
        await(() -> factory.liveOn(MUSIC, HEADPHONES));
        assertEquals(0.6f, factory.live(MUSIC).gain);
        assertTrue(factory.live(MUSIC).muted);
    }

    @Test
    void anAppWithNoOutputToTapKeepsItsStateUntilARetryTapsItAgain() {
        service.setVolume(MUSIC, 0.6f);
        service.mute(MUSIC, MuteType.mute);
        factory.failingUids.addAll(List.of(uid(SPEAKERS), uid(HEADPHONES)));

        coreAudio.defaultOutput = HEADPHONES;
        assertFalse(service.migrateToDefaultOutput());
        assertEquals(0, factory.liveCount());

        service.defaultOutputChanged();
        factory.failingUids.clear();
        await(() -> factory.liveOn(MUSIC, HEADPHONES));
        assertEquals(0.6f, factory.live(MUSIC).gain);
        assertTrue(factory.live(MUSIC).muted);
    }

    @Test
    void stopsRetryingAfterAFewAttemptsUntilTheNextChange() throws InterruptedException {
        service.setVolume(FIREFOX, 0.3f);
        factory.failingUids.add(uid(HEADPHONES));

        coreAudio.defaultOutput = HEADPHONES;
        service.defaultOutputChanged();
        await(() -> factory.attempts(HEADPHONES) == 1 + OsxProcessTapService.MAX_RETRIES);
        Thread.sleep(300);
        assertEquals(1 + OsxProcessTapService.MAX_RETRIES, factory.attempts(HEADPHONES), "retries are bounded");
        assertTrue(factory.liveOn(FIREFOX, SPEAKERS));

        factory.failingUids.clear();
        coreAudio.defaultOutput = MONITOR;
        service.defaultOutputChanged();
        await(() -> factory.liveOn(FIREFOX, MONITOR));
        assertEquals(0.3f, factory.live(FIREFOX).gain);
    }

    @Test
    void aNewChangeReplacesTheRetriesOfThePreviousOne() throws InterruptedException {
        service.destroy();
        service = service(Duration.ofMillis(150));
        service.setVolume(FIREFOX, 0.3f);
        factory.failingUids.addAll(List.of(uid(HEADPHONES), uid(MONITOR)));

        coreAudio.defaultOutput = HEADPHONES;
        service.defaultOutputChanged();
        await(() -> factory.attempts(HEADPHONES) == 1);
        coreAudio.defaultOutput = MONITOR;
        service.defaultOutputChanged();

        await(() -> factory.attempts(MONITOR) == 1 + OsxProcessTapService.MAX_RETRIES);
        Thread.sleep(500);
        assertEquals(1 + OsxProcessTapService.MAX_RETRIES, factory.attempts(MONITOR), "only the newest change's retries ran");
        assertEquals(1, factory.attempts(HEADPHONES));
    }

    @Test
    void usingTheControlRecoversATapThatCouldNotBeMoved() {
        service.setVolume(FIREFOX, 0.3f);
        service.mute(FIREFOX, MuteType.mute);
        factory.failingUids.add(uid(HEADPHONES));
        coreAudio.defaultOutput = HEADPHONES;
        service.migrateToDefaultOutput();

        factory.failingUids.clear();
        service.setVolume(FIREFOX, 0.5f);

        var tap = factory.live(FIREFOX);
        assertEquals(uid(HEADPHONES), tap.uid);
        assertEquals(0.5f, tap.gain);
        assertTrue(tap.createdMuted, "the mute survived the failed move");
    }

    @Test
    void fullVolumeForgetsATapThatCouldNotBeMoved() {
        service.setVolume(FIREFOX, 0.3f);
        factory.failingUids.addAll(List.of(uid(SPEAKERS), uid(HEADPHONES)));
        coreAudio.defaultOutput = HEADPHONES;
        service.migrateToDefaultOutput();

        service.setVolume(FIREFOX, 1);
        factory.failingUids.clear();
        coreAudio.defaultOutput = MONITOR;

        assertTrue(service.migrateToDefaultOutput());
        assertEquals(0, factory.liveCount());
        assertEquals(1, factory.created.size(), "nothing is tapped again");
    }

    @Test
    void dropsTapsOfProcessesThatEnded() {
        service.setVolume(FIREFOX, 0.3f);
        service.setVolume(MUSIC, 0.6f);
        alive.remove(MUSIC);

        coreAudio.defaultOutput = HEADPHONES;
        service.migrateToDefaultOutput();

        assertEquals(1, factory.liveCount());
        assertTrue(factory.liveOn(FIREFOX, HEADPHONES));
    }

    @Test
    void volumeAndMuteFollowTheNewOutputWithoutANotification() {
        service.setVolume(FIREFOX, 0.3f);
        coreAudio.defaultOutput = HEADPHONES;

        service.setVolume(FIREFOX, 0.4f);

        assertTrue(factory.liveOn(FIREFOX, HEADPHONES));
        assertEquals(0.4f, factory.live(FIREFOX).gain);
        assertEquals(1, factory.liveCount());
    }

    @Test
    void aDialChangeDuringAMoveEndsOnTheNewOutputWithTheNewVolume() throws InterruptedException {
        service.setVolume(FIREFOX, 0.3f);
        service.setVolume(MUSIC, 0.6f);
        factory.block();
        coreAudio.defaultOutput = HEADPHONES;
        service.defaultOutputChanged();
        assertTrue(factory.entered.await(5, TimeUnit.SECONDS), "the move started");

        var dial = Thread.ofPlatform().start(() -> service.setVolume(MUSIC, 0.2f));
        factory.release();
        dial.join(5_000);

        await(() -> factory.liveOn(FIREFOX, HEADPHONES) && factory.liveOn(MUSIC, HEADPHONES));
        assertEquals(2, factory.liveCount());
        assertEquals(0.2f, factory.live(MUSIC).gain);
        assertEquals(0.3f, factory.live(FIREFOX).gain);
    }

    @Test
    void shutdownDuringAMoveLeavesNoTapOpen() throws InterruptedException {
        service.setVolume(FIREFOX, 0.3f);
        service.setVolume(MUSIC, 0.6f);
        factory.block();
        coreAudio.defaultOutput = HEADPHONES;
        service.defaultOutputChanged();
        assertTrue(factory.entered.await(5, TimeUnit.SECONDS), "the move started");

        var shutdown = Thread.ofPlatform().start(service::destroy);
        Thread.sleep(50);
        factory.release();
        shutdown.join(5_000);

        assertFalse(shutdown.isAlive());
        assertEquals(0, factory.liveCount(), "every tap created during the move was closed");
    }

    @Test
    void nothingIsTappedAfterShutdown() {
        service.destroy();

        service.setVolume(FIREFOX, 0.3f);
        service.mute(MUSIC, MuteType.mute);
        service.defaultOutputChanged();

        assertTrue(factory.created.isEmpty());
    }

    @Test
    void doesNothingWhereProcessTapsAreUnsupported() throws InterruptedException {
        var unsupported = new OsxProcessTapService(coreAudio, factory, processes(), false, Duration.ofMillis(20));
        try {
            unsupported.setVolume(FIREFOX, 0.3f);
            coreAudio.defaultOutput = HEADPHONES;
            unsupported.defaultOutputChanged();
            Thread.sleep(100);
            assertTrue(factory.created.isEmpty());
        } finally {
            unsupported.destroy();
        }
    }

    /** Every process in {@link #alive} is the same lifetime throughout; exit notifications are left to the identity checks. */
    private ProcessIdentity.Lookup processes() {
        return new ProcessIdentity.Lookup() {
            @Override
            public @Nullable ProcessIdentity find(int pid) {
                return alive.contains(pid) ? new ProcessIdentity(pid, Instant.EPOCH) : null;
            }

            @Override
            public void onExit(ProcessIdentity identity, Runnable action) {
            }
        };
    }

    private static String uid(int deviceId) {
        return "device-" + deviceId;
    }

    private static void await(BooleanSupplier condition) {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "timed out waiting for the taps to settle");
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    /** CoreAudio with a settable default output; every process plays audio, process object = pid + 1000. */
    @Vetoed
    private static final class FakeCoreAudio extends CoreAudioWrapper {
        volatile int defaultOutput = SPEAKERS;
        final Set<Integer> withoutUid = ConcurrentHashMap.newKeySet();

        @Override
        public int getDefaultDevice(boolean output) {
            return defaultOutput;
        }

        @Override
        public @Nullable String deviceUid(int deviceId) {
            return withoutUid.contains(deviceId) ? null : uid(deviceId);
        }

        @Override
        public int translatePidToProcessObject(int pid) {
            return pid + 1000;
        }
    }

    private static final class FakeTap implements Tap {
        final int pid;
        final String uid;
        final boolean createdMuted;
        volatile float gain;
        volatile boolean muted;
        volatile boolean closed;
        volatile boolean alive = true;
        volatile Runnable onDead = () -> { };

        FakeTap(int pid, String uid, float gain, boolean muted) {
            this.pid = pid;
            this.uid = uid;
            this.gain = gain;
            this.muted = muted;
            createdMuted = muted;
        }

        @Override
        public void setGain(float gain) {
            this.gain = gain;
        }

        @Override
        public void setMuted(boolean muted) {
            this.muted = muted;
        }

        @Override
        public boolean alive() {
            return alive;
        }

        @Override
        public void whenDead(Runnable onDead) {
            this.onDead = onDead;
        }

        void die() {
            alive = false;
            onDead.run();
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    /** Records every tap; can refuse taps on some outputs, and hold a creation until released. */
    private static final class FakeTaps implements Tap.Factory {
        final List<FakeTap> created = new CopyOnWriteArrayList<>();
        final Set<String> failingUids = ConcurrentHashMap.newKeySet();
        final Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();
        final CountDownLatch entered = new CountDownLatch(1);
        volatile @Nullable Thread blockedThread;
        private volatile CountDownLatch gate = new CountDownLatch(0);

        void block() {
            gate = new CountDownLatch(1);
        }

        void release() {
            gate.countDown();
        }

        @Override
        public Tap create(int processObject, String outputDeviceUid, float initialGain, boolean initialMuted) {
            if (gate.getCount() > 0) {
                blockedThread = Thread.currentThread();
                entered.countDown();
                try {
                    gate.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            attempts.computeIfAbsent(outputDeviceUid, uid -> new AtomicInteger()).incrementAndGet();
            if (failingUids.contains(outputDeviceUid)) {
                throw new ProcessTap.TapCreationException("AudioHardwareCreateAggregateDevice", 0x21646576);
            }
            var tap = new FakeTap(processObject - 1000, outputDeviceUid, initialGain, initialMuted);
            created.add(tap);
            return tap;
        }

        int attempts(int deviceId) {
            var count = attempts.get(uid(deviceId));
            return count == null ? 0 : count.get();
        }

        FakeTap live(int pid) {
            var live = created.stream().filter(t -> t.pid == pid && !t.closed).toList();
            assertEquals(1, live.size(), "one live tap for pid " + pid);
            return live.getFirst();
        }

        boolean liveOn(int pid, int deviceId) {
            return created.stream().anyMatch(t -> t.pid == pid && !t.closed && t.uid.equals(uid(deviceId)));
        }

        long liveCount() {
            return created.stream().filter(t -> !t.closed).count();
        }
    }
}
