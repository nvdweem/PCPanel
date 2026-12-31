package com.getpcpanel.integration.keyboard.platform.linux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.Properties;
import org.freedesktop.dbus.types.UInt32;
import org.freedesktop.dbus.types.Variant;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.platform.autostart.LinuxAppEntry;
import com.getpcpanel.shortcuts.KeyCombo;
import com.getpcpanel.shortcuts.ShortcutKeys;
import com.getpcpanel.shortcuts.ShortcutStatus;
import com.getpcpanel.util.concurrent.AppThreads;
import com.getpcpanel.util.dbus.PortalGlobalShortcuts;
import com.getpcpanel.util.dbus.PortalGlobalShortcuts.Shortcut;
import com.getpcpanel.util.dbus.PortalRegistry;
import com.getpcpanel.util.dbus.PortalRequest;
import com.getpcpanel.util.dbus.PortalSettings;
import com.getpcpanel.util.dbus.SessionBus;
import com.getpcpanel.util.os.FlatpakHost;

import lombok.extern.log4j.Log4j2;

/**
 * Global shortcuts on Wayland, where the desktop decides about keys: PCPanel tells the desktop portal which shortcuts it would like,
 * the desktop asks the user, and the user may choose other keys there.
 *
 * <p>A session takes shortcuts once, so a new set needs a new session, and GNOME then asks the user again. PCPanel therefore only asks
 * when the user presses the button for it, and at a start for shortcuts that were allowed before. A shortcut has another name for the
 * desktop once its keys change, since KDE keeps the keys of a name it knows. That includes having none, after the user closed its dialog:
 * from then on it answers at once, without asking the user, so such a shortcut is asked about under a new name.
 */
@Log4j2
class PortalShortcutKeys implements ShortcutKeys {
    private static final String INTERFACE = "org.freedesktop.portal.GlobalShortcuts";
    private static final long ANSWER_S = 20;
    /** The user has to read a dialog first. */
    private static final long USER_ANSWER_S = 600;
    /** An answer within this time is the desktop's own. */
    private static final long NOBODY_ASKED_NS = 1_000_000_000;
    /** The desktop notices a new {@code .desktop} file a moment later. */
    private static final int REGISTER_TRIES = 5;
    private static final long REGISTER_RETRY_MS = 1_000;

    /** Between a shortcut's own name and what makes it a new one. */
    private static final String RENAMED = "_again_";

    /** Keys by the names of xkbcommon, where they differ from ours in lower case. */
    private static final Map<String, String> KEY_NAMES = Map.ofEntries(Map.entry("ENTER", "Return"), Map.entry("TAB", "Tab"), Map.entry("SPACE", "space"),
            Map.entry("BACK_SPACE", "BackSpace"), Map.entry("ESCAPE", "Escape"), Map.entry("DELETE", "Delete"), Map.entry("INSERT", "Insert"), Map.entry("HOME", "Home"),
            Map.entry("END", "End"), Map.entry("PAGE_UP", "Page_Up"), Map.entry("PAGE_DOWN", "Page_Down"), Map.entry("LEFT", "Left"), Map.entry("RIGHT", "Right"),
            Map.entry("UP", "Up"), Map.entry("DOWN", "Down"), Map.entry("MINUS", "minus"), Map.entry("EQUALS", "equal"), Map.entry("OPEN_BRACKET", "bracketleft"),
            Map.entry("CLOSE_BRACKET", "bracketright"), Map.entry("BACK_SLASH", "backslash"), Map.entry("SEMICOLON", "semicolon"), Map.entry("QUOTE", "apostrophe"),
            Map.entry("COMMA", "comma"), Map.entry("PERIOD", "period"), Map.entry("SLASH", "slash"), Map.entry("BACK_QUOTE", "grave"));

    /** The shortcuts that were allowed, by their name for the desktop, a line each. */
    private final Path allowedFile;
    private final String desktop;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(AppThreads.factory("shortcut-portal", true));
    private volatile List<Wanted> wanted = List.of();
    @Nullable private volatile Listener listener;
    @Nullable private volatile String unavailable;
    /** What the desktop answered: the keys by the shortcut's name there. */
    private volatile Map<String, String> bound = Map.of();
    /** The name a shortcut has for the desktop, where that isn't its own {@link #name}, by that. */
    private final Map<String, String> renamed = new ConcurrentHashMap<>();
    @Nullable private volatile String session;
    private final Map<String, CompletableFuture<PortalRequest.Response>> requests = new HashMap<>();
    /** The question the user has on the screen. */
    @Nullable private volatile CompletableFuture<PortalRequest.Response> question;
    @Nullable private DBusConnection bus;
    private boolean started;
    private int nextToken;

    PortalShortcutKeys(Path allowedFile, String desktop) {
        this.allowedFile = allowedFile;
        this.desktop = desktop;
    }

    @Override
    public void apply(List<Wanted> next, Listener receiver) {
        listener = receiver;
        wanted = next;
        if (next.isEmpty()) {
            withdraw();
        }
        worker.execute(() -> {
            if (next.isEmpty()) {
                disconnect();
                remember(Set.of());
            } else if (!started) {
                started = true;
                var allowed = allowed();
                renamed.putAll(renamed(allowed));
                if (check() && allowed.containsAll(names(next))) {
                    bind(next);
                }
            }
        });
    }

    @Override
    public State state(String id) {
        if (unavailable != null) {
            return State.UNAVAILABLE;
        }
        var want = wanted.stream().filter(candidate -> candidate.id().equals(id)).findFirst().orElse(null);
        var keys = want == null ? null : bound.get(nameNow(want));
        if (keys == null) {
            return new State(ShortcutStatus.NOT_ALLOWED, null);
        }
        return keys.isBlank() ? new State(ShortcutStatus.NO_KEY, null) : new State(ShortcutStatus.ACTIVE, keys);
    }

    @Override
    public String desktop() {
        return desktop;
    }

    @Nullable
    @Override
    public String unavailable() {
        return unavailable;
    }

    @Override
    public void ask() {
        withdraw(); // it may be behind another window, or about shortcuts from before a change
        worker.execute(() -> {
            var now = wanted;
            if (!now.isEmpty() && check()) {
                var start = System.nanoTime();
                var withoutKeys = bind(now);
                if (!withoutKeys.isEmpty() && System.nanoTime() - start < NOBODY_ASKED_NS) {
                    withoutKeys.forEach(want -> renamed.put(name(want), name(want) + RENAMED + Long.toString(System.currentTimeMillis(), 36)));
                    bind(now);
                }
            }
        });
    }

    /** Stops waiting for an answer of the user; closing the connection takes the question off the screen. */
    private void withdraw() {
        var open = question;
        if (open != null) {
            open.cancel(false);
        }
    }

    /** Whether this desktop's portal has global shortcuts. */
    private boolean check() {
        try {
            var version = connect().getRemoteObject(PortalSettings.BUS_NAME, PortalSettings.OBJECT_PATH, Properties.class).<Object>Get(INTERFACE, "version");
            log.debug("Global shortcuts of the desktop portal: version {}", version);
            unavailable = null;
            return true;
        } catch (Exception e) {
            log.info("The desktop portal has no global shortcuts: {}", e.toString());
            unavailable = "Shortcuts on Wayland need GNOME 48 or newer, KDE Plasma or Hyprland";
            disconnect();
            return false;
        }
    }

    /** Returns the shortcuts the desktop took without giving them keys. */
    private List<Wanted> bind(List<Wanted> shortcuts) {
        try {
            disconnect(); // ends the session before
            var portal = connect().getRemoteObject(PortalSettings.BUS_NAME, PortalSettings.OBJECT_PATH, PortalGlobalShortcuts.class);
            var made = ask(false, token -> portal.CreateSession(Map.of("handle_token", token, "session_handle_token", new Variant<>("pcpanel"))));
            var handle = made.results.get("session_handle").getValue().toString();
            session = handle;
            var asked = shortcuts.stream().map(want -> new Shortcut(nameNow(want),
                    Map.of("description", new Variant<>(want.name()), "preferred_trigger", new Variant<>(trigger(want.combo()))))).toList();
            var answer = ask(true, token -> portal.BindShortcuts(new DBusPath(handle), asked, "", Map.of("handle_token", token)));
            if (answer.response.intValue() != 0) {
                log.info("The desktop did not allow the shortcuts (answer {})", answer.response);
                return List.of();
            }
            bound = keys(answer.results.get("shortcuts"));
            remember(bound.keySet());
            log.info("The desktop allowed {} of {} shortcuts", bound.size(), asked.size());
            return shortcuts.stream().filter(want -> StringUtils.isBlank(bound.getOrDefault(nameNow(want), "none"))).toList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (CancellationException e) {
            log.debug("The question about the shortcuts was withdrawn");
        } catch (Exception e) {
            log.warn("The desktop could not be asked about the shortcuts", e);
        }
        return List.of();
    }

    /** Asks the portal, or through it the {@code user}, something and waits for the signal with its answer, which can come before the call returns. */
    private PortalRequest.Response ask(boolean user, Function<Variant<String>, DBusPath> call) throws Exception {
        var token = "pcpanel" + nextToken++;
        var path = PortalSettings.OBJECT_PATH + "/request/" + connect().getUniqueName().substring(1).replace('.', '_') + "/" + token;
        var answer = new CompletableFuture<PortalRequest.Response>();
        synchronized (requests) {
            requests.put(path, answer);
        }
        try {
            question = user ? answer : null;
            call.apply(new Variant<>(token));
            return answer.get(user ? USER_ANSWER_S : ANSWER_S, TimeUnit.SECONDS);
        } finally {
            question = null;
            synchronized (requests) {
                requests.remove(path);
            }
        }
    }

    /** A connection of its own: the portal ties the app's name and the session to it. */
    private DBusConnection connect() throws DBusException, InterruptedException {
        if (bus != null && bus.isConnected()) {
            return bus;
        }
        if (!FlatpakHost.inSandbox()) {
            LinuxAppEntry.ensure();
        }
        for (var attempt = 1; ; attempt++) {
            var connection = SessionBus.connectAlone();
            try {
                if (!FlatpakHost.inSandbox()) {
                    connection.getRemoteObject(PortalSettings.BUS_NAME, PortalSettings.OBJECT_PATH, PortalRegistry.class).Register(LinuxAppEntry.APP_ID, Map.of());
                }
            } catch (RuntimeException e) { // a portal from before it wanted to know, or the .desktop file isn't seen yet
                if (attempt < REGISTER_TRIES && StringUtils.contains(e.getMessage(), LinuxAppEntry.APP_ID)) {
                    closeQuietly(connection);
                    Thread.sleep(REGISTER_RETRY_MS);
                    continue;
                }
                log.info("The desktop portal does not take PCPanel's name: {}", e.toString());
            }
            connection.addSigHandler(PortalRequest.Response.class, this::onResponse);
            connection.addSigHandler(PortalGlobalShortcuts.Activated.class, signal -> onKeys(signal.session, signal.id, true));
            connection.addSigHandler(PortalGlobalShortcuts.Deactivated.class, signal -> onKeys(signal.session, signal.id, false));
            connection.addSigHandler(PortalGlobalShortcuts.ShortcutsChanged.class, signal -> {
                if (signal.session.getPath().equals(session)) {
                    bound = keys(signal.shortcuts);
                }
            });
            bus = connection;
            return connection;
        }
    }

    private void onResponse(PortalRequest.Response response) {
        synchronized (requests) {
            var waiting = requests.get(response.getPath());
            if (waiting != null) {
                waiting.complete(response);
            }
        }
    }

    private void onKeys(DBusPath from, String name, boolean pressed) {
        var receiver = listener;
        if (receiver == null || !from.getPath().equals(session)) {
            return;
        }
        wanted.stream().filter(want -> nameNow(want).equals(name)).findFirst().ifPresent(want -> {
            if (pressed) {
                receiver.pressed(want.id());
            } else {
                receiver.released(want.id());
            }
        });
    }

    private void disconnect() {
        session = null;
        bound = Map.of();
        if (bus != null) {
            closeQuietly(bus);
            bus = null;
        }
    }

    private static void closeQuietly(DBusConnection connection) {
        try {
            connection.close();
        } catch (IOException e) {
            log.debug("The session bus was gone already", e);
        }
    }

    private Set<String> allowed() {
        try {
            return Files.exists(allowedFile) ? new HashSet<>(Files.readAllLines(allowedFile)) : Set.of();
        } catch (IOException e) {
            log.warn("Could not read {}", allowedFile, e);
            return Set.of();
        }
    }

    private void remember(Set<String> names) {
        try {
            if (names.isEmpty()) {
                Files.deleteIfExists(allowedFile);
            } else {
                Files.write(allowedFile, names);
            }
        } catch (IOException e) {
            log.warn("Could not write {}", allowedFile, e);
        }
    }

    private Set<String> names(List<Wanted> shortcuts) {
        var result = new HashSet<String>();
        shortcuts.forEach(want -> result.add(nameNow(want)));
        return result;
    }

    private String nameNow(Wanted want) {
        var name = name(want);
        return renamed.getOrDefault(name, name);
    }

    /** The new names among those that were allowed, by the shortcut's own. */
    static Map<String, String> renamed(Set<String> allowed) {
        var result = new HashMap<String, String>();
        allowed.stream().filter(name -> name.contains(RENAMED)).forEach(name -> result.put(StringUtils.substringBeforeLast(name, RENAMED), name));
        return result;
    }

    static String name(Wanted want) {
        return want.id() + "-" + trigger(want.combo()).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
    }

    /** A combination in the format of the shortcuts specification: {@code CTRL+ALT+k}. */
    static String trigger(KeyCombo combo) {
        var result = new StringBuilder();
        for (var modifier : Modifier.values()) {
            if (combo.modifiers().contains(modifier)) {
                result.append(modifier == Modifier.META ? "LOGO" : modifier.name()).append('+');
            }
        }
        var key = combo.key();
        return result.append(KEY_NAMES.getOrDefault(key, key.length() == 1 ? key.toLowerCase(Locale.ROOT) : key)).toString();
    }

    /** The keys of each shortcut in an answer: a list of names with values, as structs or as plain arrays. */
    static Map<String, String> keys(@Nullable Object shortcuts) {
        var value = shortcuts instanceof Variant<?> variant ? variant.getValue() : shortcuts;
        var result = new HashMap<String, String>();
        var entries = value instanceof Object[] array ? Arrays.asList(array) : value instanceof List<?> list ? list : List.of();
        for (var entry : entries) {
            var fields = entry instanceof Shortcut shortcut ? new Object[] { shortcut.id, shortcut.values }
                    : entry instanceof List<?> list ? list.toArray() : entry instanceof Object[] array ? array : new Object[0];
            if (fields.length == 2 && fields[1] instanceof Map<?, ?> values) {
                var told = values.get("trigger_description");
                result.put(fields[0].toString(), readable(told instanceof Variant<?> variant ? variant.getValue().toString() : ""));
            }
        }
        return result;
    }

    /** GNOME tells {@code Press <Control><Alt>k}, KDE {@code Ctrl+Alt+K}. */
    static String readable(String description) {
        if (!description.contains("<")) {
            return description.strip();
        }
        var keys = StringUtils.removeStart(description, "Press ").replace("<Control>", "Ctrl+").replace("<Primary>", "Ctrl+").replace("<Super>", "Super+")
                              .replace("<Alt>", "Alt+").replace("<Shift>", "Shift+").strip();
        var key = StringUtils.substringAfterLast("+" + keys, "+");
        return StringUtils.removeEnd(keys, key) + StringUtils.capitalize(key);
    }

    @Override
    public void close() {
        worker.shutdownNow();
        var open = bus;
        if (open != null) {
            closeQuietly(open);
        }
    }
}
