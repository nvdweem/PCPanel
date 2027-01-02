package com.getpcpanel.integration.volume.platform.osx;

import java.util.Set;

/** Records what plays or what a microphone hears, for the meters and the music visualizer. */
interface OsxRecorder {
    /** What to record. */
    sealed interface Source {
        /** What these processes play, wherever they play it, at the volume they give it themselves. */
        record Processes(Set<Integer> objects) implements Source {
        }

        /** What an output plays, except these processes. */
        record Output(String uid, Set<Integer> except) implements Source {
        }

        /** What an input hears. */
        record Input(int deviceId) implements Source {
        }
    }

    /** Takes samples on CoreAudio's real-time thread, so it must neither wait nor allocate; the array is reused. */
    @FunctionalInterface
    interface Samples {
        void accept(float[] interleaved, int frames, int channels);
    }

    interface Recording extends AutoCloseable {
        int sampleRate();

        /** False once it brings nothing any more, or at another rate: the device went away or was set up anew. */
        boolean alive();

        @Override
        void close();
    }

    /** @throws ProcessTap.TapCreationException when CoreAudio refuses */
    Recording start(Source source, Samples samples);
}
