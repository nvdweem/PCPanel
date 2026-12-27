package com.getpcpanel.integration.obs;

/**
 * How long an output of OBS has run, counted on from what OBS last told.
 *
 * @param millis  what OBS told
 * @param at      when it told that, on the clock given to {@link #text}
 * @param counts  whether it goes on, which a paused recording doesn't
 */
record ObsRunTime(long millis, long at, boolean counts) {
    /** As hours, minutes and seconds: {@code 1:02:03}. */
    String text(long now) {
        var seconds = (millis + (counts ? Math.max(0, now - at) : 0)) / 1000;
        return "%d:%02d:%02d".formatted(seconds / 3600, seconds / 60 % 60, seconds % 60);
    }
}
