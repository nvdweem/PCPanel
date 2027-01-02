package com.getpcpanel.integration.volume.platform.osx;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.platform.AudioLevelMeter;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.osx.OsxRecorder.Recording;
import com.getpcpanel.integration.volume.platform.osx.OsxRecorder.Source;
import com.getpcpanel.platform.MacBuild;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Meters by recording: one recording per thing a light or meter shows (an app, the app in front, an output or an input), whose
 * loudest sample since the last read is the peak. An app or output is only recorded while something plays there, and nothing
 * is once it hasn't been asked for a few seconds. An output shows what is heard: with the volumes PCPanel gives apps.
 */
@Log4j2
@MacBuild
@ApplicationScoped
class OsxAudioLevelMeter implements AudioLevelMeter {
    /** How long a recording goes on after it was last asked for, or after its sound stopped. */
    static final long IDLE_MS = 3_000;
    /** How often it looks what plays, and so what to record. */
    static final long LOOK_MS = 500;
    /** How long it waits after a recording couldn't start. */
    static final long RETRY_MS = 5_000;

    private final OsxPlaying playing;
    private final OsxRecorder recorder;
    private final boolean supported;
    private final LongSupplier clock;
    private final Map<String, Meter> meters = new HashMap<>();
    @Nullable private OsxPlaying.Look look;
    private long lookedAt;

    @Inject
    OsxAudioLevelMeter(OsxPlaying playing, OsxRecorder recorder) {
        this(playing, recorder, OsxProcessTapService.isSupported(), System::currentTimeMillis);
    }

    OsxAudioLevelMeter(OsxPlaying playing, OsxRecorder recorder, boolean supported, LongSupplier clock) {
        this.playing = playing;
        this.recorder = recorder;
        this.supported = supported;
        this.clock = clock;
    }

    @Override
    public boolean supported() {
        return supported;
    }

    @Override
    public synchronized Levels sample() {
        var now = clock.getAsLong();
        if (look == null || now - lookedAt >= LOOK_MS) {
            look = playing.look();
            lookedAt = now;
        }
        meters.values().removeIf(meter -> {
            if (now - meter.askedAt <= IDLE_MS) {
                return false;
            }
            meter.stop();
            return true;
        });
        var current = look;
        var apps = new Apps() {
            @Override
            public float named(Collection<String> names) {
                return peak("apps:" + new TreeSet<>(names), () -> current.source(current.named(names)));
            }

            @Override
            public float focused() {
                return peak("focus", () -> current.source(current.focused()));
            }
        };
        return new Levels() {
            @Override
            public float session(AudioSession session) {
                return 0; // macOS lists none
            }

            @Override
            public float device(String deviceId) {
                return peak("device:" + deviceId, () -> current.source(deviceId));
            }

            @Override
            public float defaultOutput() {
                return peak("device:", () -> current.source((String) null));
            }

            @Override
            public Apps apps() {
                return apps;
            }
        };
    }

    private synchronized float peak(String key, Supplier<Source> source) {
        var now = clock.getAsLong();
        var meter = meters.computeIfAbsent(key, k -> new Meter());
        meter.askedAt = now;
        if (meter.lookedAt != lookedAt) {
            meter.lookedAt = lookedAt;
            meter.follow(source.get(), now);
        }
        return meter.read();
    }

    @PreDestroy
    synchronized void stop() {
        meters.values().forEach(Meter::stop);
        meters.clear();
    }

    private final class Meter {
        /** The loudest sample since the last read, as float bits, which order as the levels do. */
        private final AtomicInteger peak = new AtomicInteger();
        @Nullable private Source source;
        @Nullable private Recording recording;
        private long lookedAt = Long.MIN_VALUE;
        private long askedAt;
        private long playedAt;
        private long failedAt = Long.MIN_VALUE / 2;

        /** Records {@code wanted}; null (nothing plays there) ends the recording after a while. */
        void follow(@Nullable Source wanted, long now) {
            if (wanted == null) {
                if (recording != null && now - playedAt > IDLE_MS) {
                    stop();
                }
                return;
            }
            playedAt = now;
            if (recording != null && wanted.equals(source) && recording.alive()) {
                return;
            }
            stop();
            if (now - failedAt < RETRY_MS) {
                return;
            }
            try {
                recording = recorder.start(wanted, this::hear);
                source = wanted;
            } catch (RuntimeException e) {
                failedAt = now;
                log.debug("Unable to meter {}", wanted, e);
            }
        }

        private void hear(float[] samples, int frames, int channels) {
            var max = 0f;
            for (var i = 0; i < frames * channels; i++) {
                max = Math.max(max, Math.abs(samples[i]));
            }
            var bits = Float.floatToIntBits(Math.min(max, 1f));
            for (var seen = peak.get(); bits > seen && !peak.compareAndSet(seen, bits); ) {
                seen = peak.get();
            }
        }

        float read() {
            return Float.intBitsToFloat(peak.getAndSet(0));
        }

        void stop() {
            if (recording != null) {
                recording.close();
                recording = null;
                source = null;
                peak.set(0);
            }
        }
    }

    /** What is recorded now. */
    synchronized List<Source> recorded() {
        return meters.values().stream().map(m -> m.source).filter(Objects::nonNull).toList();
    }
}
