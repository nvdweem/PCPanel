package com.getpcpanel.platform.process;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.freedesktop.dbus.connections.AbstractConnection;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.interfaces.DBus;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.util.dbus.SessionBus;
import com.getpcpanel.util.os.FlatpakHost;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Follows the window in front on KDE Plasma through a script of PCPanel's own in KWin, which calls PCPanel whenever it
 * changes. Asking is then only reading what KWin said last. The script goes in at the first question, again when KWin was
 * restarted, and out when PCPanel closes; one that stays behind after a crash calls an address nobody has, and the next
 * start replaces it.
 */
@Log4j2
@LinuxBuild
@ApplicationScoped
class KwinFocus {
    private static final long TIMEOUT_MS = 1000;
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long CHECK_NANOS = TimeUnit.SECONDS.toNanos(10);

    @Inject Event<Object> eventBus;

    @Nullable private DBusConnection connection;
    /** KWin's address, the only caller that is listened to. */
    @Nullable private volatile String kwin;
    @Nullable private CompletableFuture<FocusAnswer> first;
    @Nullable private volatile FocusAnswer last;
    @Nullable private FocusAnswer failure;
    private long failedAt;
    private long checkedAt;

    static boolean isSession() {
        return StringUtils.containsIgnoreCase(System.getenv("XDG_CURRENT_DESKTOP"), "KDE");
    }

    FocusAnswer ask() {
        CompletableFuture<FocusAnswer> answer;
        synchronized (this) {
            var known = last;
            if (known != null) {
                checkNowAndThen();
                return known;
            }
            if (failure != null && System.nanoTime() - failedAt < RETRY_NANOS) {
                return failure;
            }
            failure = null;
            if (first == null) {
                first = start();
            }
            answer = first;
        }
        try {
            return answer.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FocusAnswer.none("interrupted");
        } catch (TimeoutException e) {
            return failed(answer, "timed out after " + TIMEOUT_MS + "ms");
        } catch (Exception e) {
            return failed(answer, String.valueOf(e.getCause()));
        }
    }

    private synchronized FocusAnswer failed(CompletableFuture<FocusAnswer> attempt, String detail) {
        var result = FocusAnswer.none(detail);
        if (first == attempt) {
            log.debug("KWin does not tell which window is in front: {}", detail);
            first = null;
            failure = result;
            failedAt = System.nanoTime();
        }
        return result;
    }

    /** Loads the script, on a thread of its own: a KWin that hangs must not hold the caller for D-Bus's own 20 seconds. */
    private CompletableFuture<FocusAnswer> start() {
        var answer = new CompletableFuture<FocusAnswer>();
        Thread.ofVirtual().name("kwin-focus").start(() -> {
            Path file = null;
            try {
                var bus = connect();
                kwin = bus.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus.class).GetNameOwner(KwinScripting.BUS_NAME);
                file = writeScript(bus.getUniqueName());
                load(bus, file);
                answer.get(TIMEOUT_MS, TimeUnit.MILLISECONDS); // KWin reads the file after the call that starts the script has returned
            } catch (Exception e) {
                answer.completeExceptionally(e);
            } finally {
                delete(file);
            }
        });
        return answer;
    }

    private static void load(DBusConnection bus, Path file) throws Exception {
        var scripting = scripting(bus);
        scripting.unloadScript(scriptName());
        var number = scripting.loadScript(file.toString(), scriptName());
        if (number < 0) {
            throw new IOException("KWin did not load the script");
        }
        try {
            bus.getRemoteObject(KwinScripting.BUS_NAME, KwinScripting.PATH + "/Script" + number, KwinScript.class).run();
        } catch (Exception e) {
            log.debug("No script {} below /Scripting", number, e);
            bus.getRemoteObject(KwinScripting.BUS_NAME, "/" + number, KwinScript.class).run();
        }
    }

    private static KwinScripting scripting(DBusConnection bus) throws Exception {
        return bus.getRemoteObject(KwinScripting.BUS_NAME, KwinScripting.PATH, KwinScripting.class);
    }

    /** One per data folder, so a second PCPanel with a folder of its own keeps its script. */
    static String scriptName() {
        return "pcpanel-focus-" + Integer.toHexString(System.getProperty("pcpanel.root", "").hashCode());
    }

    /** A file that KWin can read: from the Flatpak, the app's cache folder has the same path outside the sandbox. */
    private static Path writeScript(String address) throws IOException {
        try (var in = Objects.requireNonNull(KwinFocus.class.getResourceAsStream("/kwin/focus.js"))) {
            var script = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("@ADDRESS@", address);
            var cache = FlatpakHost.inSandbox() ? System.getenv("XDG_CACHE_HOME") : null;
            var file = cache == null ? Files.createTempFile("pcpanel-focus", ".js")
                    : Files.createTempFile(Files.createDirectories(Path.of(cache, "pcpanel")), "focus", ".js");
            return Files.writeString(file, script);
        }
    }

    private static void delete(@Nullable Path file) {
        try {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            log.debug("Could not delete {}", file, e);
        }
    }

    private void focused(@Nullable String caller, String pid, String windowClass, String title) {
        if (caller == null || !caller.equals(kwin)) {
            log.debug("Ignored a focused window from {}", caller);
            return;
        }
        var answer = FocusAnswer.of(NumberUtils.toInt(pid, 0), StringUtils.trimToNull(windowClass), StringUtils.trimToNull(title));
        FocusAnswer before;
        synchronized (this) {
            before = last;
            last = answer;
            if (first != null) {
                first.complete(answer);
                first = null;
            }
        }
        // KWin names no window for a moment between two; the regular look every second finds one that stays away.
        if (answer.window() != null && (before == null || before.window() == null || before.window().pid() != answer.window().pid())) {
            Thread.ofVirtual().name("kwin-focus-changed").start(() -> eventBus.fire(new FrontWindowChangedEvent()));
        }
    }

    /** Whether the script still runs: KWin may have been restarted, or another program may have unloaded it. */
    private void checkNowAndThen() {
        var now = System.nanoTime();
        if (now - checkedAt < CHECK_NANOS) {
            return;
        }
        checkedAt = now;
        Thread.ofVirtual().name("kwin-focus-check").start(() -> {
            try {
                if (scripting(connect()).isScriptLoaded(scriptName())) {
                    return;
                }
            } catch (Exception e) {
                log.debug("Could not ask KWin for the script", e);
            }
            synchronized (this) {
                last = null; // the next question loads it again
            }
        });
    }

    private synchronized DBusConnection connect() throws Exception {
        if (connection == null || !connection.isConnected()) {
            var bus = SessionBus.connect();
            bus.exportObject(KwinFocusListener.PATH, new Listener(this));
            connection = bus;
            last = null; // a script that is still there calls the previous address
        }
        return connection;
    }

    void stop(@Observes ShutdownEvent event) {
        DBusConnection bus;
        synchronized (this) {
            bus = connection;
        }
        if (bus == null) {
            return;
        }
        try {
            var unload = CompletableFuture.runAsync(() -> {
                try {
                    scripting(bus).unloadScript(scriptName());
                } catch (Exception e) {
                    log.debug("Could not take the script out of KWin", e);
                }
            }, task -> Thread.ofVirtual().start(task));
            unload.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("KWin did not answer while PCPanel closed", e);
        }
    }

    /** The object KWin calls. */
    public static final class Listener implements KwinFocusListener {
        private final KwinFocus focus;

        Listener(KwinFocus focus) {
            this.focus = focus;
        }

        @Override
        public void Focused(String pid, String windowClass, String title) {
            var call = AbstractConnection.getCallInfo();
            focus.focused(call == null ? null : call.getSource(), pid, windowClass, title);
        }

        @Override
        public String getObjectPath() {
            return PATH;
        }
    }
}
