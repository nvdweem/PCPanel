package com.getpcpanel.platform.process;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

/**
 * The windows as the desktop itself lists them, native Wayland ones included: through PCPanel's extension on GNOME and a
 * script in KWin ({@code kwin/windows.js}) on KDE. Their titles are only asked for, and only given, while the user allows
 * it ({@code Save.windowTitles}).
 */
@LinuxBuild
@ApplicationScoped
public class DesktopWindows {
    @Inject SaveService save;
    @Inject GnomeFocus gnome;

    private volatile boolean feedTitles;
    private boolean closed;
    private final KwinFeed feed = new KwinFeed("windows", script -> script.replace("@TITLES@", String.valueOf(feedTitles)), told -> {
    });

    /** {@code title} is null when it has none or titles are not allowed. */
    public record DesktopWindow(int pid, @Nullable String windowClass, @Nullable String title, boolean attention) {
    }

    /** Whether this desktop can list its windows. */
    public static boolean isSession() {
        return GnomeFocus.isSession() || KwinFocus.isSession();
    }

    public boolean titlesAllowed() {
        return save.get().isWindowTitles();
    }

    /** Empty when the desktop does not tell, such as on GNOME without the extension. */
    public Optional<List<DesktopWindow>> list() {
        if (GnomeFocus.isSession()) {
            return gnome.windows().map(DesktopWindows::readGnome);
        }
        return KwinFocus.isSession() ? askKwin() : Optional.empty();
    }

    /** One at a time with taking the script out, which would otherwise take out the one just loaded. */
    private synchronized Optional<List<DesktopWindow>> askKwin() {
        if (closed) {
            return Optional.empty();
        }
        followSetting();
        return Optional.ofNullable(readKwin(feed.ask()));
    }

    static List<DesktopWindow> readGnome(List<String> texts) {
        var result = new ArrayList<DesktopWindow>();
        for (var i = 0; i + 3 < texts.size(); i += 4) {
            result.add(new DesktopWindow(Integer.parseInt(texts.get(i)), StringUtils.trimToNull(texts.get(i + 1)), StringUtils.trimToNull(texts.get(i + 2)),
                    "attention".equals(texts.get(i + 3))));
        }
        return result;
    }

    @Nullable
    static List<DesktopWindow> readKwin(KwinFeed.Told told) {
        var json = told.json();
        if (json == null) {
            return null;
        }
        var result = new ArrayList<DesktopWindow>();
        for (var w : json) {
            result.add(new DesktopWindow(w.path("pid").asInt(0), StringUtils.trimToNull(w.path("windowClass").asString("")), StringUtils.trimToNull(w.path("title").asString("")),
                    w.path("attention").asBoolean(false)));
        }
        return result;
    }

    /** Puts the script in again when it was loaded with the other choice about titles. */
    private synchronized void followSetting() {
        var titles = titlesAllowed();
        if (feedTitles != titles) {
            feed.stop();
            feedTitles = titles;
        }
    }

    /** No longer allowed: the script that sends titles goes out at once, not at the next question. */
    void onSave(@Observes SaveEvent event) {
        if (feedTitles != event.save().isWindowTitles()) {
            Thread.ofVirtual().name("desktop-windows").start(this::followSetting);
        }
    }

    synchronized void stop(@Observes ShutdownEvent event) {
        closed = true;
        feed.stop();
    }
}
