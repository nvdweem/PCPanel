package com.getpcpanel.integration.volume.overlay;

import java.time.Duration;
import java.util.Optional;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.platform.process.KwinPanels;
import com.getpcpanel.platform.process.KwinPanels.Taken;
import com.getpcpanel.util.CdiHelper;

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
    @Nullable private volatile Long failedAt;

    /** KWin 5 on Wayland gives the window the clicks meant for what lies under it, however empty its input area is. */
    static boolean usable(@Nullable String display, @Nullable String kdeVersion, @Nullable String waylandDisplay) {
        return X11Client.isLocal(display) && !("5".equals(kdeVersion) && StringUtils.isNotBlank(waylandDisplay));
    }

    @Override
    public boolean available() {
        return usable;
    }

    @Override
    public boolean works() {
        return usable && failedAt == null;
    }

    @Override
    public boolean show(OverlayFrame frame) throws X11Exception {
        if (!connected()) {
            return false;
        }
        var monitors = client.monitors(); // asked each time: a monitor can come and go
        var monitor = monitors.stream().filter(X11Monitor::primary).findFirst().orElse(monitors.getFirst());
        var scale = client.scale(); // X measures in the screen's pixels, whatever scaling the desktop has
        var free = freeOfPanels(client, monitor);
        var picture = frame.picture(scale, Math.round(free.width() / scale), Math.round(free.height() / scale));
        var at = frame.place().scaled(scale).in(free, picture.pixelWidth(), picture.pixelHeight());
        window.takePointer(!picture.areas().isEmpty());
        window.show(picture.pixels(), at.width(), at.height(), at.x(), at.y());
        return true;
    }

    /** The server only tells of the mouse where the window takes its clicks too. */
    @Override
    @Nullable
    public Mouse mouse() {
        var at = client != null && client.isOpen() ? window.pointer() : null;
        return at == null ? null : new Mouse(at.x(), at.y(), at.clicked());
    }

    static Rect freeOfPanels(X11Client client, X11Monitor monitor) throws X11Exception {
        var taken = KwinPanels.isSession() ? CdiHelper.getBean(KwinPanels.class).on(monitor.name()) : Optional.<Taken>empty();
        if (taken.isPresent()) {
            return without(taken.get(), monitor);
        }
        var free = client.freeOfPanels(monitor);
        return new Rect(free.x(), free.y(), free.width(), free.height());
    }

    static Rect without(Taken taken, X11Monitor monitor) {
        var left = (int) Math.round(taken.left() * monitor.width());
        var top = (int) Math.round(taken.top() * monitor.height());
        var right = (int) Math.round(taken.right() * monitor.width());
        var bottom = (int) Math.round(taken.bottom() * monitor.height());
        return new Rect(monitor.x() + left, monitor.y() + top, monitor.width() - left - right, monitor.height() - top - bottom);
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
