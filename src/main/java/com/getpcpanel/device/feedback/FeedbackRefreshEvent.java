package com.getpcpanel.device.feedback;

/** Asks for device {@code serial} to show its controls' state again, all of them (an output test just ended on it). */
public record FeedbackRefreshEvent(String serial) {
}
