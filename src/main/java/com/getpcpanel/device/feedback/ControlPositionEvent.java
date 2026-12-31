package com.getpcpanel.device.feedback;

/** A virtual device's control {@code index} stands at {@code value} (0–255) now, as what it controls changed: nobody moved it, so no action runs. */
public record ControlPositionEvent(String serial, int index, int value) {
}
