package com.getpcpanel.alerts;

import javax.annotation.Nullable;

/**
 * What a notification can show in a display's text, {@code {{ notification.… }}}: the app it is about, and as far as its
 * trigger tells them, how many wait and the title and text of the newest.
 *
 * @param trigger the trigger's name ({@code NOTIFICATION}, {@code WINDOW_TITLE}, …), which decides what the rest holds
 */
public record NotificationVars(@Nullable String trigger, @Nullable String app, @Nullable Integer count, @Nullable String title, @Nullable String text) {
    public static final NotificationVars NONE = new NotificationVars(null, null, null, null, null);
}
