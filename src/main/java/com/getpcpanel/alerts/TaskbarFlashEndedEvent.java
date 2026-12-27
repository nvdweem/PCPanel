package com.getpcpanel.alerts;

/** No window of an app asks for attention any more, as it was opened or closed; {@code exe} as in {@link TaskbarFlashEvent}. */
public record TaskbarFlashEndedEvent(String exe) {
}
