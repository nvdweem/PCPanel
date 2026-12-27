package com.getpcpanel.alerts.platform.linux;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.alerts.TaskbarFlashEndedEvent;
import com.getpcpanel.alerts.TaskbarFlashEvent;
import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.platform.process.DesktopWindows;
import com.getpcpanel.platform.process.DesktopWindows.DesktopWindow;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.sun.jna.Pointer;

import io.quarkus.runtime.Startup;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The Linux counterpart of the taskbar flash: a window that asks for attention, marked "demands attention" or "urgent"
 * (how chat apps flag a new message), reported as a {@link TaskbarFlashEvent} with its program's file name, and as a
 * {@link TaskbarFlashEndedEvent} once none of its windows does. Looks once a
 * second, only while a taskbar-flash notification light is switched on. The desktop itself tells which windows ask
 * ({@link DesktopWindows}); when it does not, they are the X11 windows, which on Wayland are those of apps that run
 * through XWayland.
 */
@Log4j2
@Startup
@LinuxBuild
@ApplicationScoped
public class LinuxAttentionMonitor {
    private static final long POLL_MS = 1_000;
    /** How often to look whether a taskbar-flash light was added. */
    private static final long IDLE_MS = 2_000;
    /** How long to wait after the X display could not be opened. */
    private static final long RETRY_MS = 30_000;
    /** {@code XUrgencyHint} in the {@code WM_HINTS} flags. */
    private static final int URGENCY_HINT = 1 << 8;

    /** While the X11 windows are watched, how many polls until the desktop is asked again. */
    private static final int DESKTOP_AGAIN = 60;

    @Inject AlertService alerts;
    @Inject DesktopWindows desktop;
    @Inject LinuxPrograms programs;
    @Inject Event<Object> eventBus;

    private volatile boolean running;
    @Nullable private Thread thread;

    @PostConstruct
    void start() {
        running = true;
        thread = new Thread(this::run, "linux-attention-monitor");
        thread.setDaemon(true);
        thread.start();
    }

    @PreDestroy
    void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void run() {
        while (running) {
            var wait = IDLE_MS;
            if (wanted() && watchDesktop()) {
                continue;
            }
            if (wanted() && StringUtils.isNotBlank(System.getenv("DISPLAY"))) {
                try {
                    if (!watch()) {
                        wait = RETRY_MS;
                    }
                } catch (Throwable t) {
                    log.debug("Attention monitor stopped: {}", t.toString());
                    wait = RETRY_MS;
                }
            }
            if (!sleep(wait)) {
                return;
            }
        }
    }

    private boolean wanted() {
        try {
            return alerts.waitsFor(AlertTrigger.TASKBAR_FLASH);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Follows the desktop's own list of windows for as long as it gives one; false when it never did. */
    private boolean watchDesktop() {
        var before = desktop.list().map(this::asking).orElse(null);
        if (before == null) {
            return false;
        }
        log.info("Following the desktop's windows for attention requests (taskbar-flash notification lights)");
        while (sleep(POLL_MS) && wanted()) {
            var now = desktop.list().map(this::asking).orElse(null);
            if (now == null) {
                break;
            }
            tell(before, now);
            before = now;
        }
        return true;
    }

    /** How many windows of each program ask for attention. */
    private Map<String, Integer> asking(List<DesktopWindow> windows) {
        var result = new HashMap<String, Integer>();
        for (var window : windows) {
            var program = window.attention() ? programs.of(window) : "";
            if (!program.isEmpty()) {
                result.merge(program, 1, Integer::sum);
            }
        }
        programs.keepOnly(windows);
        return result;
    }

    /**
     * Programs of which another window asks, and those of which none does any more. The window itself tells when it was
     * opened, as the program in front can go by another name than its executable (a Flatpak's id, a name cut short).
     */
    void tell(Map<String, Integer> before, Map<String, Integer> now) {
        for (var program : moreOften(before, now)) {
            log.debug("{} asks for attention", program);
            eventBus.fire(new TaskbarFlashEvent(program));
        }
        for (var program : before.keySet()) {
            if (!now.containsKey(program)) {
                eventBus.fire(new TaskbarFlashEndedEvent(program));
            }
        }
    }

    static List<String> moreOften(Map<String, Integer> before, Map<String, Integer> now) {
        return now.entrySet().stream().filter(e -> e.getValue() > before.getOrDefault(e.getKey(), 0)).map(Map.Entry::getKey).sorted().toList();
    }

    /**
     * Polls until no taskbar-flash light is configured any more; false when there is no X display to watch or the
     * connection to it broke.
     */
    private boolean watch() {
        var display = LinuxXcb.X11.INSTANCE.XOpenDisplay(null);
        if (display == null) {
            log.debug("Attention monitor: no X display");
            return false;
        }
        var connection = LinuxXcb.X11Xcb.INSTANCE.XGetXCBConnection(display);
        try {
            var x = LinuxXcb.X11.INSTANCE;
            var root = (int) x.XDefaultRootWindow(display);
            var atoms = new Atoms((int) x.XInternAtom(display, "_NET_CLIENT_LIST", false), (int) x.XInternAtom(display, "_NET_WM_STATE", false),
                    (int) x.XInternAtom(display, "_NET_WM_STATE_DEMANDS_ATTENTION", false), (int) x.XInternAtom(display, "WM_HINTS", false),
                    (int) x.XInternAtom(display, "_NET_WM_PID", false), (int) x.XInternAtom(display, "WM_CLASS", false));
            log.info("Watching X11 windows for attention requests (taskbar-flash notification lights)");
            Map<String, Integer> before = Map.of();
            for (var polls = 1; running && wanted(); polls++) {
                if (polls % DESKTOP_AGAIN == 0 && desktop.list().isPresent()) {
                    return true;
                }
                if (LinuxXcb.broken(connection)) {
                    log.debug("Attention monitor: the X connection broke");
                    return false;
                }
                var now = new HashMap<String, Integer>();
                for (var window : LinuxXcb.property32(connection, root, atoms.clientList())) {
                    if (wantsAttention(connection, window, atoms)) {
                        LinuxXcb.program(connection, window, atoms.pid(), atoms.wmClass()).ifPresent(exe -> now.merge(exe, 1, Integer::sum));
                    }
                }
                tell(before, now);
                before = now;
                if (!sleep(POLL_MS)) {
                    break;
                }
            }
            return true;
        } finally {
            LinuxXcb.closeDisplay(display, connection);
        }
    }

    private record Atoms(int clientList, int state, int demandsAttention, int hints, int pid, int wmClass) {
    }

    private static boolean wantsAttention(Pointer connection, int window, Atoms atoms) {
        for (var state : LinuxXcb.property32(connection, window, atoms.state())) {
            if (state == atoms.demandsAttention()) {
                return true;
            }
        }
        var hints = LinuxXcb.property32(connection, window, atoms.hints());
        return hints.length > 0 && (hints[0] & URGENCY_HINT) != 0;
    }

    private boolean sleep(long ms) {
        try {
            Thread.sleep(ms);
            return running;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
