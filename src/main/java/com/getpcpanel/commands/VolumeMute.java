package com.getpcpanel.commands;

import javax.annotation.Nullable;

/**
 * What a volume action does to the mute of what it controls. Stored as two switches ({@code unMuteOnVolumeChange} and
 * {@code muteAtZero}); muting at 0 always unmutes above it, so a control can never leave its target muted at a level.
 */
public enum VolumeMute {
    leaveAlone,
    unmuteOnChange,
    muteAtZero;

    /**
     * The highest level that counts as 0: about the lowest 1% of a control's travel with the logarithmic curve, for one
     * that rests a step above its end. What shows as 0% would be too much: that curve stays under 0.5% for 9% of the travel.
     */
    private static final float ZERO = 0.0005f;

    public static VolumeMute of(boolean unmuteOnChange, boolean muteAtZero) {
        if (muteAtZero) {
            return VolumeMute.muteAtZero;
        }
        return unmuteOnChange ? VolumeMute.unmuteOnChange : leaveAlone;
    }

    /** Whether the target is muted at {@code level} (0..1); null leaves its mute alone. */
    @Nullable
    public Boolean mutedAt(float level) {
        return switch (this) {
            case leaveAlone -> null;
            case unmuteOnChange -> false;
            case muteAtZero -> level <= ZERO;
        };
    }

    /** {@link #mutedAt} for a reading of a control; restoring a level at startup mutes at 0 but never unmutes. */
    @Nullable
    public Boolean mutedAt(float level, boolean initial) {
        var muted = mutedAt(level);
        return initial && !Boolean.TRUE.equals(muted) ? null : muted;
    }

    /** Whether setting a level above 0 unmutes the target. */
    public boolean unmutes() {
        return this != leaveAlone;
    }
}
