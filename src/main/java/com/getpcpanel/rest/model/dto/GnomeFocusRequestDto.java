package com.getpcpanel.rest.model.dto;

/** Installs PCPanel's GNOME Shell extension, or removes it. */
public record GnomeFocusRequestDto(boolean installed) {
}
