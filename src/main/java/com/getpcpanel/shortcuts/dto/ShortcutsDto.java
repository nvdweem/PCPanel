package com.getpcpanel.shortcuts.dto;

import java.util.List;

import jakarta.annotation.Nullable;

/**
 * @param desktop     the desktop that has to allow shortcuts, null where none has to
 * @param unavailable why shortcuts can't work here, null when they can
 */
public record ShortcutsDto(@Nullable String desktop, @Nullable String unavailable, List<ShortcutStateDto> states) {
}
