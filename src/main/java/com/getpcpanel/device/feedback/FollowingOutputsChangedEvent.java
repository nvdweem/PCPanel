package com.getpcpanel.device.feedback;

import java.util.Set;

/**
 * Which outputs of device {@code serial} follow something, by output index: a light with a condition template or whose
 * button's actions report a state, an LED ring showing a level, and every meter (it shows its source). A light only lit
 * while held, or fixed on or off, and a ring set to show nothing, are not among them.
 */
public record FollowingOutputsChangedEvent(String serial, Set<Integer> outputs) {
    public FollowingOutputsChangedEvent {
        outputs = Set.copyOf(outputs);
    }
}
