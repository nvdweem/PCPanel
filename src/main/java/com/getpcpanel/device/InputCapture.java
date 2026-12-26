package com.getpcpanel.device;

import javax.annotation.Nullable;

/**
 * Something that takes over a device's controls for a while, such as the app picker a button opens: while it holds a
 * control, that control's readings go to it instead of to the control's actions. Asked by the input interpreter for
 * every reading, after button debouncing, so implementations answer quickly and say no when nothing is held.
 */
public interface InputCapture {
    /**
     * Whether the capture takes this knob or slider reading (0..255); {@code ticks} the steps a control that sends
     * steps turned (negative downwards), else null.
     */
    boolean captureAnalog(String serial, int index, int value, @Nullable Integer ticks);

    /** Whether the capture takes this button press. */
    boolean capturePress(String serial, int button);

    /** Whether the capture takes this button release: one whose press it took. */
    boolean captureRelease(String serial, int button);
}
