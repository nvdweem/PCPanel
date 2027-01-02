package com.getpcpanel.integration.volume.platform.osx;

import java.util.function.LongSupplier;

import javax.annotation.Nullable;

import com.getpcpanel.integration.visualizer.Downmixer;
import com.getpcpanel.integration.volume.platform.LoopbackCapture;
import com.getpcpanel.integration.volume.platform.osx.OsxRecorder.Recording;
import com.getpcpanel.integration.volume.platform.osx.OsxRecorder.Source;
import com.getpcpanel.platform.MacBuild;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Records what an output plays, as it is heard, or an input, through {@link OsxRecorder}, mixed down to mono at about 22 kHz
 * into a ring that {@link #read} drains. Once something else should be recorded (the default device it follows changed, or
 * PCPanel started or stopped setting an app's volume) it reports itself broken, so the caller starts it again.
 */
@Log4j2
@MacBuild
@ApplicationScoped
class OsxLoopbackCapture implements LoopbackCapture {
    static final long CHECK_MS = 1_000;

    private final OsxPlaying playing;
    private final SndCtrlOsx sndCtrl;
    private final OsxRecorder recorder;
    private final boolean supported;
    private final LongSupplier clock;
    @Nullable private Recording recording;
    @Nullable private Ring ring;
    @Nullable private Source source;
    @Nullable private String deviceId;
    private boolean input;
    private int rate = 22_050;
    private long checkedAt;

    @Inject
    OsxLoopbackCapture(OsxPlaying playing, SndCtrlOsx sndCtrl, OsxRecorder recorder) {
        this(playing, sndCtrl, recorder, OsxProcessTapService.isSupported(), System::currentTimeMillis);
    }

    OsxLoopbackCapture(OsxPlaying playing, SndCtrlOsx sndCtrl, OsxRecorder recorder, boolean supported, LongSupplier clock) {
        this.playing = playing;
        this.sndCtrl = sndCtrl;
        this.recorder = recorder;
        this.supported = supported;
        this.clock = clock;
    }

    @Override
    public boolean supported() {
        return supported;
    }

    @Override
    @Nullable
    public String unavailableReason() {
        return supported ? null : "The music visualizer needs macOS 14.4 or newer.";
    }

    @Override
    public synchronized boolean start(@Nullable String deviceId, boolean input) {
        stop();
        this.deviceId = deviceId;
        this.input = input;
        var wanted = wanted();
        if (wanted == null) {
            return false;
        }
        var filling = new Ring();
        try {
            recording = recorder.start(wanted, filling);
        } catch (RuntimeException e) {
            log.debug("Unable to record {}", wanted, e);
            return false;
        }
        var factor = Downmixer.factorFor(recording.sampleRate());
        rate = recording.sampleRate() / factor;
        filling.factor = factor;
        ring = filling;
        source = wanted;
        checkedAt = clock.getAsLong();
        return true;
    }

    @Nullable
    private Source wanted() {
        var id = deviceId == null && input ? sndCtrl.defaultRecorder() : deviceId;
        return id == null && input ? null : playing.look().source(id);
    }

    @Override
    @PreDestroy
    public synchronized void stop() {
        if (recording != null) {
            recording.close();
            recording = null;
        }
        ring = null;
        source = null;
    }

    @Override
    public int sampleRate() {
        return rate;
    }

    @Override
    public synchronized int read(float[] into) {
        if (recording == null) {
            return 0;
        }
        var now = clock.getAsLong();
        if (now - checkedAt >= CHECK_MS) {
            checkedAt = now;
            var wanted = wanted();
            // Null is an output on which nothing plays now: silence, which the caller notices itself.
            if (!recording.alive() || wanted != null && !wanted.equals(source)) {
                return -1;
            }
        }
        return ring.read(into);
    }

    /** The samples of one recording: half a second, of which the oldest go when nobody reads. */
    static final class Ring implements OsxRecorder.Samples {
        private static final int SIZE = 16_384;

        /** Set once the recording's rate is known; what arrives before is left out. */
        private volatile int factor;
        private final float[] ring = new float[SIZE];
        private float[] mono = new float[0];
        @Nullable private Downmixer mixer;
        private int mixedChannels;
        private int head;
        private int size;

        @Override
        public void accept(float[] interleaved, int frames, int channels) {
            if (factor == 0) {
                return;
            }
            if (mixer == null || mixedChannels != channels) {
                mixer = new Downmixer(channels, factor);
                mixedChannels = channels;
            }
            if (mono.length < frames) {
                mono = new float[frames];
            }
            var n = mixer.process(interleaved, frames, mono, 0);
            synchronized (this) {
                for (var i = 0; i < n; i++) {
                    ring[head] = mono[i];
                    head = (head + 1) % SIZE;
                }
                size = Math.min(size + n, SIZE);
            }
        }

        synchronized int read(float[] into) {
            var n = Math.min(size, into.length);
            var start = (head - size + SIZE) % SIZE;
            for (var i = 0; i < n; i++) {
                into[i] = ring[(start + i) % SIZE];
            }
            size -= n;
            return n;
        }
    }
}
