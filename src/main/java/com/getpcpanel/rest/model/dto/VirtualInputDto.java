package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/**
 * Something done with the mouse on a virtual device's control {@code control} (its index). {@code value} is the position
 * (0–255) of a {@code move} and the steps (negative downwards) of a {@code turn}.
 */
public record VirtualInputDto(int control, Gesture kind, @Nullable Integer value) {
    public enum Gesture {
        press, release,
        /** Takes hold of a turning control, which then stays where the mouse has it until {@code letGo}. */
        grab, letGo,
        move, turn,
        /** Still held: what is held is let go of when this stays away. */
        hold
    }
}
