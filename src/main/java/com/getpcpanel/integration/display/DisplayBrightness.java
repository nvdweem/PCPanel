package com.getpcpanel.integration.display;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.integration.display.DisplayPower.DisplayInfo;

/**
 * The brightness of the monitors. One build-time implementation per platform, reached from the command layer via
 * {@link com.getpcpanel.util.CdiHelper}. Best-effort: a failure is logged, never thrown.
 *
 * <p>In every method an empty list of ids means all monitors whose brightness can be set.
 */
public interface DisplayBrightness {
    /** The monitors whose brightness can be set; asks the monitors, so it can take seconds. */
    List<DisplayInfo> list();

    /** Sets the brightness, 0..1. Returns at once: the newest level is written as soon as the monitors take it. */
    void set(List<String> ids, float level);

    /** The brightness, 0..1, as last read or set, of the first of these monitors that has one. Never waits. */
    @Nullable
    Float level(List<String> ids);
}
