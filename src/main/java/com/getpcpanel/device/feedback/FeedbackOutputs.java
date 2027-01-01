package com.getpcpanel.device.feedback;

import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;

/**
 * What a connected device can show, and the way to show it: a motor fader or LED ring moves to a level, a light goes
 * on, off or blinks, a display shows text. Each write is sent only when it differs from what the device shows; the device
 * itself holds a fader still while a hand is on it.
 */
public interface FeedbackOutputs {
    enum Kind {
        /** A position, 0–255: a motor fader, an LED ring, or where an encoder's ticks start. */
        level,
        light,
        text,
        /** An audio level, 0–255, shown on a row of LEDs; its source decides it, not a control's actions. */
        meter,
        /** The icon or text on a button, which only a virtual device can change. */
        face
    }

    /**
     * One thing the device can show, on the control at {@code index}.
     *
     * @param width the characters a text output holds, 0 when not known
     * @param rect  where the control sits in the device's drawing, null when it has no place there
     * @param shows whether the device shows it: false for a relative control's level, which only seeds its ticks
     */
    record Output(int index, String controlId, ControlKind controlKind, Kind kind, int width, @Nullable Rect rect, boolean shows) {
        public Output(int index, String controlId, ControlKind controlKind, Kind kind) {
            this(index, controlId, controlKind, kind, 0, null, true);
        }

        public Output(int index, String controlId, ControlKind controlKind, Kind kind, int width) {
            this(index, controlId, controlKind, kind, width, null, true);
        }
    }

    String serial();

    List<Output> outputs();

    void writeLevel(int index, int value);

    /** Shows {@code value} (0–255) on a level output without taking it as where the control turns from. */
    default void showLevel(int index, int value) {
        writeLevel(index, value);
    }

    /** Takes {@code value} (0–255) as where a relative control turns from, without showing it. */
    default void seedLevel(int index, int value) {
    }

    void writeLight(int index, LightState state);

    /**
     * What the control was last told to show, as {@code kind}: a level or meter 0–255, a {@link LightState}, a text or a {@link ControlFace};
     * null when it was told nothing yet.
     */
    @Nullable
    default Object shown(int index, Kind kind) {
        return null;
    }

    /** What the display at {@code index} shows for {@code text}; null when it shows no text. */
    @Nullable
    default ShownText asShown(int index, String text) {
        return null;
    }

    /** The index of the control a meter follows, or -1. */
    default int followedIndex(int index) {
        return -1;
    }

    /** Shows an audio level (0–255) on a meter. */
    default void showMeter(int index, int value) {
    }

    /**
     * Shows a frame of the music visualizer: a level (0–255) on each level output and meter in {@code levels}, a state
     * on each light in {@code lights}. Those outputs are the visualizer's until it lets them go: feedback no longer
     * reaches them. An output held before and missing from this frame is let go.
     */
    default void showVisual(Map<Integer, Integer> levels, Map<Integer, LightState> lights) {
    }

    /** Lets go of every output the visualizer holds: they go dark, and feedback shows on them again. */
    default void releaseVisual() {
    }

    /** Shows {@code text}, one line per line of the display. */
    void writeText(int index, String text);

    /** Puts {@code face} on a button; null for what its template gives it. */
    default void writeFace(int index, @Nullable ControlFace face) {
    }

    /** Turns every light off and clears every display, leaving faders where they are. */
    void blank();
}
