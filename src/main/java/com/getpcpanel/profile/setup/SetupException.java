package com.getpcpanel.profile.setup;

/** A setup that can't be imported here; the message says why, for the person importing it. */
public class SetupException extends RuntimeException {
    public SetupException(String message) {
        super(message);
    }
}
