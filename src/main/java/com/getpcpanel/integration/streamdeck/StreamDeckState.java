package com.getpcpanel.integration.streamdeck;

/** What stands between a button and an action on Stream Deck's MCP Deck. */
public enum StreamDeckState {
    /** The integration is switched off in PCPanel's settings. */
    disabled,
    /** No Stream Deck app with an MCP server (8.0 or newer) here. */
    notInstalled,
    /** The Stream Deck app is not running. */
    notRunning,
    /** The MCP Deck is switched off in Stream Deck's preferences. */
    deckOff,
    /** Stream Deck runs but gave no usable answer. */
    unavailable,
    /** The actions on the MCP Deck are known. */
    ready
}
