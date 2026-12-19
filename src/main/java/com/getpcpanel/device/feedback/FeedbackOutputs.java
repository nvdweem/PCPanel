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
    record Output(int index, String controlId, ControlKind controlKind, Kind kind) {
    }

    String serial();

    List<Output> outputs();

    void writeLevel(int index, int value);

    void writeLight(int index, LightState state);

    /** Shows {@code text}, one line per line of the display. */
    void writeText(int index, String text);

    /** Turns every light off and clears every display, leaving faders where they are. */
    void blank();
}
