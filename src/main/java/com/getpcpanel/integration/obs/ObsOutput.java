package com.getpcpanel.integration.obs;

/** An output of OBS (recording, streaming, the virtual camera, the replay buffer) and whether it runs. */
public enum ObsOutput {
    record, stream, virtualCam, replayBuffer;

    /** Whether it runs ({@code active}) and, for a recording, whether it is paused. */
    public record State(boolean active, boolean paused) {
        public static final State OFF = new State(false, false);
    }
}
