package com.getpcpanel.shortcuts;

import javax.annotation.Nullable;

import com.getpcpanel.commands.Commands;

/**
 * A key combination that runs actions whichever program is in front, as the save file holds it.
 *
 * @param id       tells it from the others; never shown
 * @param keys     the combination as the key recorder writes it ({@code Ctrl+Alt+K}); null or blank until it is chosen
 * @param pressed  what runs when the keys go down
 * @param released what runs when they come up
 * @param device   the serial of the device that actions about a device are for; null or blank for the one used last
 */
public record GlobalShortcut(String id, @Nullable String keys, @Nullable Commands pressed, @Nullable Commands released, @Nullable String device) {
}
