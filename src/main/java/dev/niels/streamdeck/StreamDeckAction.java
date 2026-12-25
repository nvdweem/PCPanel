package dev.niels.streamdeck;

import java.util.List;

/**
 * An action on Stream Deck's MCP Deck.
 *
 * @param id       stays the same while the action is on the deck: Stream Deck keeps it in its profile file
 * @param title    the title the user gave the action; empty without one
 * @param typeName what the plugin calls this kind of action, such as "Toggle Mute"
 * @param description what the plugin says this kind of action does; empty when it says nothing
 * @param row      0-based
 * @param column   0-based
 * @param state    the state it is in now, an index into {@code states}
 * @param states   the plugin's name of each state, such as on and off; empty strings where it gives none. What a state
 *                 stands for, and which comes first, differs per plugin
 */
public record StreamDeckAction(String id, String title, String typeName, String description, int row, int column, int state, List<String> states) {
}
