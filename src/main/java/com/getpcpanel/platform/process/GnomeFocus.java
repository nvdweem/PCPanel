package com.getpcpanel.platform.process;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.freedesktop.dbus.connections.impl.DBusConnection;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.util.dbus.SessionBus;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * Asks PCPanel's GNOME Shell extension which window is in front. The extension answers only the holder of
 * {@link GnomeFocusedWindow#CLIENT_NAME}, which the session bus gives to one connection at a time, so this keeps it from
 * the first question until PCPanel closes.
 */
@Log4j2
@LinuxBuild
@ApplicationScoped
class GnomeFocus {
    private static final long TIMEOUT_MS = 1000;
    @Nullable private DBusConnection connection;

    /** {@code window} is null while none is in front; {@code answered} false when the extension gave no answer, for {@code detail}. */
    record Answer(boolean answered, @Nullable GnomeWindow window, String detail) {
    }

    record GnomeWindow(int pid, @Nullable String windowClass, @Nullable String title) {
    }

    static boolean isSession() {
        return StringUtils.containsIgnoreCase(System.getenv("XDG_CURRENT_DESKTOP"), "GNOME");
    }

    Answer ask() {
        // On a thread of its own: a shell that hangs must not hold the caller for D-Bus's own 20 seconds.
        var answer = CompletableFuture.supplyAsync(this::askNow, task -> Thread.ofVirtual().name("gnome-focus").start(task));
        try {
            return answer.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Answer(false, null, "interrupted");
        } catch (TimeoutException e) {
            return new Answer(false, null, "timed out after " + TIMEOUT_MS + "ms");
        } catch (ExecutionException e) {
            return new Answer(false, null, String.valueOf(e.getCause()));
        }
    }

    /** Whether the extension is switched on in this session. */
    boolean isRunning() {
        try {
            return SessionBus.hasOwner(connect(), GnomeFocusedWindow.BUS_NAME);
        } catch (Exception e) {
            log.debug("Could not ask the session bus for the GNOME Shell extension", e);
            return false;
        }
    }

    private Answer askNow() {
        try {
            var bus = connect();
            if (!SessionBus.hasOwner(bus, GnomeFocusedWindow.BUS_NAME)) {
                return new Answer(false, null, "the extension is not running");
            }
            return read(bus.getRemoteObject(GnomeFocusedWindow.BUS_NAME, GnomeFocusedWindow.PATH, GnomeFocusedWindow.class).Get());
        } catch (Exception e) {
            return new Answer(false, null, e.toString());
        }
    }

    static Answer read(List<String> window) {
        var pid = window.size() < 3 ? 0 : NumberUtils.toInt(window.getFirst(), 0);
        if (pid <= 0) {
            return new Answer(true, null, "no window is focused");
        }
        return new Answer(true, new GnomeWindow(pid, StringUtils.trimToNull(window.get(1)), StringUtils.trimToNull(window.get(2))), "resolved the focused window (pid " + pid + ")");
    }

    private synchronized DBusConnection connect() throws Exception {
        if (connection == null || !connection.isConnected()) {
            var bus = SessionBus.connect();
            try {
                bus.requestBusName(GnomeFocusedWindow.CLIENT_NAME);
            } catch (Exception e) {
                bus.close();
                throw e;
            }
            connection = bus;
        }
        return connection;
    }
}
