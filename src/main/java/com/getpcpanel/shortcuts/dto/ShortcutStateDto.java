package com.getpcpanel.shortcuts.dto;

import com.getpcpanel.shortcuts.ShortcutStatus;

import jakarta.annotation.Nullable;

/** @param keys the keys the desktop gave the shortcut, where the desktop decides about them */
public record ShortcutStateDto(String id, ShortcutStatus status, @Nullable String keys) {
}
