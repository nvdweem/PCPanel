package dev.niels.streamdeck;

/**
 * An action on Stream Deck's MCP Deck.
 *
 * @param id       stays the same while the action is on the deck: Stream Deck keeps it in its profile file
 * @param title    the title the user gave the action; empty without one
 * @param typeName what the plugin calls this kind of action, such as "Toggle Mute"
 * @param row      0-based
 * @param column   0-based
 */
public record StreamDeckAction(String id, String title, String typeName, int row, int column) {
}
