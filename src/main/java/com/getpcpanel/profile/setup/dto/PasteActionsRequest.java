package com.getpcpanel.profile.setup.dto;

import javax.annotation.Nullable;

/** A paste on device {@code serial}: the text on the system's clipboard, null when it can't be read. */
public record PasteActionsRequest(String serial, @Nullable String text) {
}
