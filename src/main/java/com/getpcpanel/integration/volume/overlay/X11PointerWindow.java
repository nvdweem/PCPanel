package com.getpcpanel.integration.volume.overlay;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.platform.process.Kdotool;
import com.getpcpanel.platform.process.LinuxProcessHelper;
import com.getpcpanel.platform.process.LinuxProcessHelper.WindowTool;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.util.os.ProcessHelper;

import dev.niels.x11.X11Client;
import dev.niels.x11.X11Exception;
import dev.niels.x11.X11Monitor;
import dev.niels.x11.X11PictureWindow;
import dev.niels.x11.X11PictureWindow.MouseEvent;
import lombok.extern.log4j.Log4j2;

/**
 * An X11 window that takes the mouse, on Wayland through XWayland, as {@link X11OverlaySurface}. No window manager focuses it,
 * and a button that goes down on it keeps the mouse there until it is up.
 */
@Log4j2
class X11PointerWindow implements PointerWindow {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration ASK_TIMEOUT = Duration.ofSeconds(1);
    private static final Pattern LOCATION = Pattern.compile("x:(-?\\d+)(?:\\.\\d+)?\\s+y:(-?\\d+)");
    private static final int LEFT = 1;
    private static final int RIGHT = 3;
    private static final int WHEEL_UP = 4;
    private static final int WHEEL_DOWN = 5;

    private final BlockingQueue<MouseEvent> events = new LinkedBlockingQueue<>();
    @Nullable private X11Client client;
    @Nullable private X11PictureWindow window;
    private Rect at = new Rect(0, 0, 0, 0);
    private boolean visible;
    private boolean down;

    @Override
    public boolean available() {
        if (client != null && client.isOpen()) {
            return true;
        }
        if (!X11OverlaySurface.usable(System.getenv("DISPLAY"), System.getenv("KDE_SESSION_VERSION"), System.getenv("WAYLAND_DISPLAY"))) {
            return false;
        }
        visible = false;
        try {
            client = X11Client.connect(TIMEOUT);
            window = client.createPictureWindow("PCPanel virtual device");
            window.takePointer(true);
            window.onMouse(events::add);
            return true;
        } catch (X11Exception e) {
            if (client != null) {
                client.close();
            }
            client = null;
            log.info("A virtual device has no X11 window: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public Optional<Screen> screenAt(Point place) throws X11Exception {
        for (var monitor : client.monitors()) {
            if (place.x() >= monitor.x() && place.y() >= monitor.y() && place.x() < monitor.x() + monitor.width() && place.y() < monitor.y() + monitor.height()) {
                return Optional.of(screen(monitor));
            }
        }
        return Optional.empty();
    }

    @Override
    public Screen primaryScreen() throws X11Exception {
        var monitors = client.monitors();
        return screen(monitors.stream().filter(X11Monitor::primary).findFirst().orElse(monitors.getFirst()));
    }

    private Screen screen(X11Monitor monitor) throws X11Exception {
        return new Screen(X11OverlaySurface.freeOfPanels(client, monitor), client.scale());
    }

    /** On Wayland the X server only knows of the mouse while it is over a window of X; KWin tells it anyway. */
    @Override
    @Nullable
    public Point mouse() throws X11Exception, InterruptedException {
        if (StringUtils.isBlank(System.getenv("WAYLAND_DISPLAY"))) {
            var mouse = client.mouse();
            return new Point(mouse[0], mouse[1]);
        }
        var tool = CdiHelper.getBean(LinuxProcessHelper.class).windowTool();
        if (tool.kind() != WindowTool.Kind.KDOTOOL) {
            return null;
        }
        try {
            var answer = Kdotool.run(CdiHelper.getBean(ProcessHelper.class), ASK_TIMEOUT, Map.of(), tool.command(), "getmouselocation");
            return location(String.join(" ", answer.stdout()), client.scale());
        } catch (IOException e) {
            log.debug("KWin does not tell where the mouse is: {}", e.getMessage());
            return null;
        }
    }

    /** KWin measures in units, X in pixels. */
    @Nullable
    static Point location(String answer, float scale) {
        var found = LOCATION.matcher(answer);
        return found.find() ? new Point(Math.round(Integer.parseInt(found.group(1)) * scale), Math.round(Integer.parseInt(found.group(2)) * scale)) : null;
    }

    @Override
    public void show(int[] pixels, Rect place, int top, int rows) throws X11Exception {
        if (!visible || place.width() != at.width() || place.height() != at.height()) {
            window.show(pixels, place.width(), place.height(), place.x(), place.y());
            visible = true;
        } else {
            window.update(pixels, top, rows);
        }
        at = place;
    }

    @Override
    public void move(int x, int y) throws X11Exception {
        at = new Rect(x, y, at.width(), at.height());
        window.move(x, y);
    }

    @Override
    public List<Input> inputs(int millis) throws X11Exception, InterruptedException {
        var inputs = new ArrayList<Input>();
        for (var event = events.poll(millis, TimeUnit.MILLISECONDS); event != null; event = events.poll()) {
            read(event, inputs);
        }
        if (!client.isOpen()) {
            throw new X11Exception("the connection to the X server is closed");
        }
        window.refresh();
        return inputs;
    }

    void read(MouseEvent event, List<Input> inputs) {
        var x = event.x();
        var y = event.y();
        if (down && !event.leftHeld()) { // the desktop took the mouse, and with it the release
            down = false;
            inputs.add(new Input(Kind.lost, x, y));
        }
        switch (event.button()) {
            case 0 -> inputs.add(new Input(Kind.move, x, y));
            case LEFT -> {
                if (event.pressed()) {
                    down = true;
                    inputs.add(new Input(Kind.down, x, y));
                } else if (down) {
                    down = false;
                    inputs.add(new Input(Kind.up, x, y));
                }
            }
            case RIGHT -> {
                if (!event.pressed()) {
                    inputs.add(new Input(Kind.menu, x, y));
                }
            }
            case WHEEL_UP, WHEEL_DOWN -> {
                if (event.pressed()) {
                    inputs.add(new Input(Kind.scroll, x, y, event.button() == WHEEL_UP ? 1 : -1));
                }
            }
            default -> {
            }
        }
    }

    @Override
    public void hide() throws X11Exception {
        down = false;
        visible = false;
        if (client != null && client.isOpen()) {
            window.hide();
        }
        events.clear();
    }
}
