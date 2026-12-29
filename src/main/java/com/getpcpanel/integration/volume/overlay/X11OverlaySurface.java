package com.getpcpanel.integration.volume.overlay;

import java.time.Duration;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;

import dev.niels.x11.X11Client;
import dev.niels.x11.X11Exception;
import dev.niels.x11.X11Monitor;
import dev.niels.x11.X11PictureWindow;
import lombok.extern.log4j.Log4j2;

/**
 * The overlay as an X11 window, on any Linux desktop with an X server: on Wayland that is XWayland, whose windows may
 * still choose their own place and stay on top, which Wayland's own may not.
 */
@Log4j2
class X11OverlaySurface implements OverlaySurface {
    /** Long enough for a desktop that only starts XWayland once a program connects. */
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final long RETRY_NANOS = Duration.ofSeconds(30).toNanos();

    private final boolean usable = usable(System.getenv("DISPLAY"), System.getenv("KDE_SESSION_VERSION"), System.getenv("WAYLAND_DISPLAY"));
    @Nullable private X11Client client;
    @Nullable private X11PictureWindow window;
    @Nullable private Long failedAt;

    /** KWin 5 on Wayland gives the window the clicks meant for what lies under it, however empty its input area is. */
    static boolean usable(@Nullable String display, @Nullable String kdeVersion, @Nullable String waylandDisplay) {
        return X11Client.isLocal(display) && !("5".equals(kdeVersion) && StringUtils.isNotBlank(waylandDisplay));
    }

    @Override
    public boolean available() {
        return usable;
    }

    @Override
    public boolean show(OverlayFrame frame) throws X11Exception {
        if (!connected()) {
            return false;
        }
        var picture = frame.picture();
        var monitors = client.monitors(); // asked each time: a monitor can come and go
        var monitor = monitors.stream().filter(X11Monitor::primary).findFirst().orElse(monitors.getFirst());
        var at = frame.place().on(new Rect(monitor.x(), monitor.y(), monitor.width(), monitor.height()), picture.width(), picture.height());
        window.show(picture.premultiplied(), at.width(), at.height(), at.x(), at.y());
        return true;
    }

    private boolean connected() {
        if (client != null && client.isOpen()) {
            return true;
        }
        if (failedAt != null && System.nanoTime() - failedAt < RETRY_NANOS) {
            return false;
        }
        disconnect();
        try {
            client = X11Client.connect(TIMEOUT);
            window = client.createPictureWindow("PCPanel overlay");
            failedAt = null;
            return true;
        } catch (X11Exception e) {
            disconnect();
            failedAt = System.nanoTime();
            log.info("The overlay has no X11 window: {}", e.getMessage());
            return false;
        }
    }

    private void disconnect() {
        if (client != null) {
            client.close();
        }
        client = null;
        window = null;
    }

    @Override
    public void hide() throws X11Exception {
        if (client != null && client.isOpen()) {
            window.hide();
        }
    }

    @Override
    public void idle() throws X11Exception {
        if (client != null && client.isOpen()) {
            window.refresh();
        }
    }
}
