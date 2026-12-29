package com.getpcpanel.platform.process;

import java.util.Optional;
import java.util.function.UnaryOperator;

import com.getpcpanel.platform.LinuxBuild;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * The space panels take on KDE Plasma ({@code kwin/panels.js}): KWin 6 on Wayland does not tell X11 programs, and nowhere
 * does the space it does tell include the gap around a floating panel.
 */
@LinuxBuild
@ApplicationScoped
public class KwinPanels {
    private final KwinFeed feed = new KwinFeed("panels", UnaryOperator.identity(), told -> {
    });

    /** What panels take of a screen on each side, from 0 to 1 of its width or height. */
    public record Taken(double left, double top, double right, double bottom) {
    }

    public static boolean isSession() {
        return KwinFocus.isSession();
    }

    /** Empty when KWin does not tell, as on Plasma 5. */
    public Optional<Taken> on(String screen) {
        return read(feed.ask(), screen);
    }

    static Optional<Taken> read(KwinFeed.Told told, String screen) {
        if (told.json() != null) {
            for (var s : told.json()) {
                if (screen.equals(s.path("name").asString(""))) {
                    return Optional.of(new Taken(s.path("left").asDouble(0), s.path("top").asDouble(0), s.path("right").asDouble(0), s.path("bottom").asDouble(0)));
                }
            }
        }
        return Optional.empty();
    }

    void stop(@Observes ShutdownEvent event) {
        feed.stop();
    }
}
