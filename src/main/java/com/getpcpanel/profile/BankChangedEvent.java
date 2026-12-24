package com.getpcpanel.profile;

/** Profile {@code profile} of device {@code serial} now runs bank {@code name}. */
public record BankChangedEvent(String serial, String profile, String name) {
}
