package com.getpcpanel.device.feedback;

import java.util.List;

import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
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
        text
    }

    /** One thing the device can show, on the control at {@code index}. */
    /** {@code width}: the characters a text output holds, 0 when not known. */
    record Output(int index, String controlId, ControlKind controlKind, Kind kind, int width) {
        public Output(int index, String controlId, ControlKind controlKind, Kind kind) {
            this(index, controlId, controlKind, kind, 0);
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

    /** Shows {@code text}, one line per line of the display. */
    void writeText(int index, String text);

    /** Turns every light off and clears every display, leaving faders where they are. */
    void blank();
}
