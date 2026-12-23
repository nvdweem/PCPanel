package com.getpcpanel.alerts;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

/** The desktop notifications apps are showing. One implementation per platform; best-effort, never throws. */
public interface NotificationWatch {
    /** Apps (exe stem or handler id, lower-case) with at least one live notification right now. */
    Set<String> appsWithNotifications();

    /**
     * {@link #appsWithNotifications()}, each with a number that grows with every new notification from that app (an
     * arrival time or a counter), so a new notification counts even while an older one is still listed.
     */
    default Map<String, Long> newestNotifications() {
        return appsWithNotifications().stream().collect(Collectors.toMap(Function.identity(), app -> 0L));
    }

    /**
     * The apps with live notifications, each with what is known of them: {@link #newestNotifications()}'s number, how many
     * there are, and the title and text of the newest one where the platform tells them.
     */
    default Map<String, Info> notifications() {
        return newestNotifications().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> new Info(e.getValue(), 1, null, null)));
    }

    /**
     * What is known of one app's notifications.
     *
     * @param newest a number that grows with every new notification from the app
     * @param count  how many it has in the notification center (or the desktop's notification list)
     * @param title  the title of the newest one (for a chat app, who sent it); null when not known
     * @param text   the text of the newest one; null when not known
     */
    record Info(long newest, int count, @Nullable String title, @Nullable String text) {
    }

    /** Handler ids seen, for the UI's source picker. */
    default Set<String> sources() {
        return Set.of();
    }

    /** Why notifications can't be followed here, for the settings page; {@code null} when they can. */
    @Nullable
    default String unavailable() {
        return null;
    }
}
