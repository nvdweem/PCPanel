package com.getpcpanel.device.feedback;

/** PCPanel's window or a browser tab with it opened ({@code open}), or the last one closed. */
public record UiOpenEvent(boolean open) {
}
