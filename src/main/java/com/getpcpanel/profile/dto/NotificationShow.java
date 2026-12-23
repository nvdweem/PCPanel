package com.getpcpanel.profile.dto;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * How one control shows its notifications when more than one is active, the same on every profile: the top one, or each
 * in turn for {@code turnSeconds}, going from one to the next at once or in a flow (a crossfade of {@value #FLOW_MS} ms,
 * part of the turn). Only lights with a color have a flow; a light that is only on or off always shows the top one.
 *
 * @param allInTurn   show every active notification in turn rather than the top one
 * @param turnSeconds how long each turn lasts; null is {@value #DEFAULT_TURN_SECONDS}
 * @param atOnce      go to the next one at once rather than flowing into it
 */
@JsonInclude(JsonInclude.Include.NON_DEFAULT)
public record NotificationShow(boolean allInTurn, @Nullable Integer turnSeconds, boolean atOnce) {
    public static final NotificationShow DEFAULT = new NotificationShow(false, null, false);
    public static final int DEFAULT_TURN_SECONDS = 2;
    public static final int MIN_TURN_SECONDS = 1;
    public static final int MAX_TURN_SECONDS = 60;
    /** How long flowing from one notification into the next takes. */
    public static final int FLOW_MS = 800;

    /** The length of a turn in milliseconds, clamped. */
    @JsonIgnore
    public long turnMs() {
        return Math.clamp(turnSeconds == null ? DEFAULT_TURN_SECONDS : turnSeconds, MIN_TURN_SECONDS, MAX_TURN_SECONDS) * 1000L;
    }

    @JsonIgnore
    public boolean isDefault() {
        return DEFAULT.equals(this) || !allInTurn && !atOnce && (turnSeconds == null || turnSeconds == DEFAULT_TURN_SECONDS);
    }
}
