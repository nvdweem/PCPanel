package com.getpcpanel.platform.process;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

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
        try {
            return read(call(GnomeFocusedWindow::Get));
        } catch (IOException e) {
            return FocusAnswer.none(e.getMessage());
        }
    }

    /** What {@link GnomeFocusedWindow#Windows()} answers; empty without an answer, also from the extension of an older version. */
    Optional<List<String>> windows() {
        try {
            return Optional.of(call(GnomeFocusedWindow::Windows));
        } catch (IOException e) {
            log.debug("GNOME does not list its windows: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** On a thread of its own: a shell that hangs must not hold the caller for D-Bus's own 20 seconds. */
    private List<String> call(Function<GnomeFocusedWindow, List<String>> question) throws IOException {
        var answer = new CompletableFuture<List<String>>();
        Thread.ofVirtual().name("gnome-focus").start(() -> {
            try {
                var bus = connect();
                if (!SessionBus.hasOwner(bus, GnomeFocusedWindow.BUS_NAME)) {
                    throw new IOException("the extension is not running");
                }
                answer.complete(question.apply(bus.getRemoteObject(GnomeFocusedWindow.BUS_NAME, GnomeFocusedWindow.PATH, GnomeFocusedWindow.class)));
            } catch (Exception e) {
                answer.completeExceptionally(e);
            }
        });
        try {
            return answer.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } catch (TimeoutException e) {
            throw new IOException("timed out after " + TIMEOUT_MS + "ms", e);
        } catch (ExecutionException e) {
            throw new IOException(e.getCause() instanceof IOException known ? known.getMessage() : String.valueOf(e.getCause()), e);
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
