package com.getpcpanel.rest.model.dto;

import javax.annotation.Nullable;

/**
 * PCPanel's GNOME Shell extension, which tells it which app is in front.
 *
 * @param supported   this is a GNOME session
 * @param installed   its files are in place; GNOME loads them at the next login
 * @param running     it is switched on in this session
 * @param unavailable why it can't be installed here, for the user; null when it can
 */
public record GnomeFocusDto(boolean supported, boolean installed, boolean running, @Nullable String unavailable) {
}
