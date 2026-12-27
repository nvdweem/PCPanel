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

    static boolean isSession() {
        return StringUtils.containsIgnoreCase(System.getenv("XDG_CURRENT_DESKTOP"), "GNOME");
    }

    FocusAnswer ask() {
        // On a thread of its own: a shell that hangs must not hold the caller for D-Bus's own 20 seconds.
        var answer = CompletableFuture.supplyAsync(this::askNow, task -> Thread.ofVirtual().name("gnome-focus").start(task));
        try {
            return answer.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FocusAnswer.none("interrupted");
        } catch (TimeoutException e) {
            return FocusAnswer.none("timed out after " + TIMEOUT_MS + "ms");
        } catch (ExecutionException e) {
            return FocusAnswer.none(String.valueOf(e.getCause()));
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

    private FocusAnswer askNow() {
        try {
            var bus = connect();
            if (!SessionBus.hasOwner(bus, GnomeFocusedWindow.BUS_NAME)) {
                return FocusAnswer.none("the extension is not running");
            }
            return read(bus.getRemoteObject(GnomeFocusedWindow.BUS_NAME, GnomeFocusedWindow.PATH, GnomeFocusedWindow.class).Get());
        } catch (Exception e) {
            return FocusAnswer.none(e.toString());
        }
    }

    static FocusAnswer read(List<String> window) {
        return window.size() < 3 ? FocusAnswer.of(0, null, null)
                : FocusAnswer.of(NumberUtils.toInt(window.getFirst(), 0), StringUtils.trimToNull(window.get(1)), StringUtils.trimToNull(window.get(2)));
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
