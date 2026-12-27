package com.getpcpanel.platform.process;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import javax.annotation.Nullable;

import org.freedesktop.dbus.connections.AbstractConnection;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.interfaces.DBus;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getpcpanel.util.dbus.SessionBus;
import com.getpcpanel.util.os.FlatpakHost;

import lombok.extern.log4j.Log4j2;

/**
 * What one script of PCPanel's own in KWin tells, by calling PCPanel whenever it changes. Asking is then only reading what
 * KWin said last. The script goes in at the first question, again when KWin was restarted, and out when nobody asks any
 * more or PCPanel closes; one that stays behind after a crash calls an address nobody has, and the next start replaces it.
 */
@Log4j2
class KwinFeed {
    private static final long TIMEOUT_MS = 1000;
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long CHECK_NANOS = TimeUnit.SECONDS.toNanos(10);
    /** Nobody asked for so long: the script goes out at KWin's next call. */
    private static final long IDLE_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String name;
    private final UnaryOperator<String> prepare;
    private final Consumer<Told> onChange;

    @Nullable private DBusConnection connection;
    /** KWin's address, the only caller that is listened to. */
    @Nullable private volatile String kwin;
    @Nullable private CompletableFuture<Told> first;
    @Nullable private volatile Told last;
    @Nullable private Told failure;
    private long failedAt;
    private long checkedAt;
    private long askedAt;

    /** {@code json} is null when KWin told nothing, for {@code detail}. */
    record Told(@Nullable JsonNode json, String detail) {
    }

    /**
     * @param name     the script's file name in {@code src/main/resources/kwin/}, without {@code .js}
     * @param prepare  fills in what the script leaves open, besides PCPanel's address
     * @param onChange gets everything KWin tells, on the bus's own thread
     */
    KwinFeed(String name, UnaryOperator<String> prepare, Consumer<Told> onChange) {
        this.name = name;
        this.prepare = prepare;
        this.onChange = onChange;
    }

    Told ask() {
        CompletableFuture<Told> answer;
        synchronized (this) {
            askedAt = System.nanoTime();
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
            return new Told(null, "interrupted");
        } catch (TimeoutException e) {
            return failed(answer, "timed out after " + TIMEOUT_MS + "ms");
        } catch (Exception e) {
            return failed(answer, String.valueOf(e.getCause()));
        }
    }

    private synchronized Told failed(CompletableFuture<Told> attempt, String detail) {
        var result = new Told(null, detail);
        if (first == attempt) {
            log.debug("KWin does not tell PCPanel {}: {}", name, detail);
            first = null;
            failure = result;
            failedAt = System.nanoTime();
        }
        return result;
    }

    /** Loads the script, on a thread of its own: a KWin that hangs must not hold the caller for D-Bus's own 20 seconds. */
    private CompletableFuture<Told> start() {
        var answer = new CompletableFuture<Told>();
        Thread.ofVirtual().name("kwin-" + name).start(() -> {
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

    private void load(DBusConnection bus, Path file) throws Exception {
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
    String scriptName() {
        return "pcpanel-" + name + "-" + Integer.toHexString(System.getProperty("pcpanel.root", "").hashCode());
    }

    /** A file that KWin can read: from the Flatpak, the app's cache folder has the same path outside the sandbox. */
    private Path writeScript(String address) throws IOException {
        try (var in = Objects.requireNonNull(KwinFeed.class.getResourceAsStream("/kwin/" + name + ".js"))) {
            var script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            script = prepare.apply(script).replace("@ADDRESS@", address);
            var cache = FlatpakHost.inSandbox() ? System.getenv("XDG_CACHE_HOME") : null;
            var file = cache == null ? Files.createTempFile("pcpanel-" + name, ".js")
                    : Files.createTempFile(Files.createDirectories(Path.of(cache, "pcpanel")), name, ".js");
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

    private void told(@Nullable String caller, String text) {
        if (caller == null || !caller.equals(kwin)) {
            log.debug("Ignored a message for {} from {}", name, caller);
            return;
        }
        Told now;
        try {
            now = new Told(JSON.readTree(text), "KWin told PCPanel");
        } catch (JsonProcessingException e) {
            log.debug("KWin told something unreadable for {}", name, e);
            return;
        }
        synchronized (this) {
            if (System.nanoTime() - askedAt > IDLE_NANOS) {
                Thread.ofVirtual().name("kwin-" + name + "-idle").start(this::stop);
                return;
            }
            last = now;
            if (first != null) {
                first.complete(now);
                first = null;
            }
        }
        onChange.accept(now);
    }

    /** Whether the script still runs: KWin may have been restarted, or another program may have unloaded it. */
    private void checkNowAndThen() {
        var now = System.nanoTime();
        if (now - checkedAt < CHECK_NANOS) {
            return;
        }
        checkedAt = now;
        Thread.ofVirtual().name("kwin-" + name + "-check").start(() -> {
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
            bus.exportObject(KwinListener.PATH + name, new Listener(this));
            connection = bus;
            last = null; // a script that is still there calls the previous address
        }
        return connection;
    }

    /** Takes the script out; the next question puts it back. */
    void stop() {
        DBusConnection bus;
        synchronized (this) {
            bus = connection;
            last = null;
        }
        if (bus == null) {
            return;
        }
        try {
            CompletableFuture.runAsync(() -> {
                try {
                    scripting(bus).unloadScript(scriptName());
                } catch (Exception e) {
                    log.debug("Could not take the script out of KWin", e);
                }
            }, task -> Thread.ofVirtual().start(task)).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("KWin did not answer", e);
        }
    }

    /** The object KWin calls. */
    public static final class Listener implements KwinListener {
        private final KwinFeed feed;

        Listener(KwinFeed feed) {
            this.feed = feed;
        }

        @Override
        public void Tell(String json) {
            var call = AbstractConnection.getCallInfo();
            feed.told(call == null ? null : call.getSource(), json);
        }

        @Override
        public String getObjectPath() {
            return PATH + feed.name;
        }
    }
}
