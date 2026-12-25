package dev.niels.streamdeck;

import lombok.Getter;

/** Stream Deck did not do what was asked; {@link #getReason()} tells what to do about it. */
@Getter
public class StreamDeckException extends Exception {
    public enum Reason {
        /** The MCP Deck is switched off in Stream Deck's preferences. */
        deckOff,
        /** The action is not on the MCP Deck (any more). */
        actionMissing,
        /** The session is unknown to Stream Deck, so the request was refused; a new client gets a new one. */
        sessionExpired,
        /** No usable answer: the connection ended, the deadline passed or Stream Deck reported something else. */
        failed
    }

    private final transient Reason reason;

    public StreamDeckException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }
}
