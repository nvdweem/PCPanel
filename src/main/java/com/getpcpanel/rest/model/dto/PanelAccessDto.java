package com.getpcpanel.rest.model.dto;

/**
 * Whether Linux sees a PCPanel and lets this user open it, for the help shown while none is connected. Both are false on
 * other systems.
 *
 * @param attached a PCPanel is plugged in
 * @param blocked  a plugged-in PCPanel can't be opened by this user, because the udev rule is missing or not applied yet
 */
public record PanelAccessDto(boolean attached, boolean blocked) {
}
