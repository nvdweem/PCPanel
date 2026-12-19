package com.getpcpanel.profile;

/** Control {@code control} of device {@code serial} now runs bank {@code index} (0 being its own actions). */
public record BankChangedEvent(String serial, int control, int index) {
}
