package com.getpcpanel.platform.process;

import java.util.function.UnaryOperator;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.platform.LinuxBuild;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

/** Follows the window in front on KDE Plasma ({@code kwin/focus.js}), and tells when another one came to the front. */
@LinuxBuild
@ApplicationScoped
class KwinFocus {
    @Inject Event<Object> eventBus;

    final KwinFeed feed = new KwinFeed("focus", UnaryOperator.identity(), this::changed);
    private int frontPid;

    static boolean isSession() {
        return StringUtils.containsIgnoreCase(System.getenv("XDG_CURRENT_DESKTOP"), "KDE");
    }

    FocusAnswer ask() {
        return read(feed.ask());
    }

    static FocusAnswer read(KwinFeed.Told told) {
        var json = told.json();
        return json == null ? FocusAnswer.none(told.detail())
                : FocusAnswer.of(json.path("pid").asInt(0), StringUtils.trimToNull(json.path("windowClass").asString("")), StringUtils.trimToNull(json.path("title").asString("")));
    }

    /** KWin names no window for a moment between two; the regular look every second finds one that stays away. */
    private void changed(KwinFeed.Told told) {
        var window = read(told).window();
        if (window != null && window.pid() != frontPid) {
            frontPid = window.pid();
            Thread.ofVirtual().name("kwin-focus-changed").start(() -> eventBus.fire(new FrontWindowChangedEvent()));
        }
    }

    void stop(@Observes ShutdownEvent event) {
        feed.stop();
    }
}
