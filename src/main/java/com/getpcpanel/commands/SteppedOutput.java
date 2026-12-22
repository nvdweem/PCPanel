package com.getpcpanel.commands;

import javax.annotation.Nullable;

/**
 * An action that sends a value of its own (MQTT, OSC, HTTP, Home Assistant) and that a control that sends steps moves
 * between its lowest and highest value by its own change per step; see {@link ValueSteps}.
 */
public interface SteppedOutput {
    @Nullable
    Double getMin();

    @Nullable
    Double getMax();

    /** The change per step, in the action's own values. */
    @Nullable
    Double getStepValue();

    /** Where it reads the current value, as a {@link StepReadings} key; null when nothing is filled in. */
    @Nullable
    String readingKey();

    /** What it sends to (a topic, an address, an action), which names the value it sent last. */
    String sentKey();

    /** After the highest value comes the lowest, and before the lowest the highest; else it stops at both. */
    @Nullable
    Boolean getWrap();

    /** Where it reads gives no answer: it goes on from the value it sent last, instead of sending nothing. */
    default boolean noAnswerGoesOn() {
        return false;
    }
}
