package com.getpcpanel.integration.keyboard.platform.linux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder;
import org.freedesktop.dbus.exceptions.DBusExecutionException;
import org.freedesktop.dbus.interfaces.DBus;
import org.freedesktop.dbus.interfaces.Properties;
import org.freedesktop.dbus.types.Variant;

import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.integration.media.MediaPlayback.Song;
import com.getpcpanel.util.os.ProcessHelper;

import lombok.extern.log4j.Log4j2;

/**
 * Linux media keys on Wayland, where {@link LinuxKeyboard} had better press no {@code XF86Audio*} key, and for
 * sessions with no X server, where it can't. Controls the active media player directly
 * through MPRIS on the session D-Bus — the same mechanism {@code playerctl} uses — so play/pause, next,
 * previous and stop keep working. {@code mute} is a <em>system-volume</em> action with no MPRIS
 * equivalent, so it is not handled here.
 *
 * <p>dbus-java is the same stack the tray and logind detection already use, so this works in the
 * GraalVM native image. A short-lived connection is opened per press (button presses are rare), and
 * any failure degrades to a logged warning rather than taking down the command handler. A player that refuses
 * calls from the Flatpak sandbox is reached through {@link HostMpris}.
 */
@Log4j2
final class LinuxMprisMediaControl {
    static final String MPRIS_PREFIX = "org.mpris.MediaPlayer2.";
    static final String MPRIS_PATH = "/org/mpris/MediaPlayer2";
    static final String PLAYER_IFACE = "org.mpris.MediaPlayer2.Player";
    static final String TITLE = "xesam:title";
    static final String ARTIST = "xesam:artist";
    private static final AtomicBoolean muteWarned = new AtomicBoolean();
    /** Bus name of the player the last key went to: play/pause resumes the one it paused. */
    @Nullable private static volatile String lastPlayer;

    private LinuxMprisMediaControl() {
    }

    /** @return false when there is no player to control */
    static boolean sendMediaKey(VolumeButton button, ProcessHelper processes) {
        if (button == VolumeButton.mute) {
            // MPRIS controls a player, not the system mixer; there is no portable mute here.
            if (muteWarned.compareAndSet(false, true)) {
                log.warn("Media 'mute' has no MPRIS equivalent; cannot mute without an X server on this session");
            }
            return false;
        }
        // Catch Throwable: a missing/unreachable D-Bus class surfaces as a LinkageError in the native
        // image, and media control is non-essential — it must never crash the command handler.
        try (var connection = DBusConnectionBuilder.forSessionBus()
                                                   .transportConfig()
                                                   .configureSasl()
                                                   // Resolve the uid ourselves so dbus-java never falls back to
                                                   // com.sun.security.auth.module.UnixSystem for SASL EXTERNAL (#86).
                                                   .withSaslUid(currentUid())
                                                   .back()
                                                   .back()
                                                   .build()) {
            var host = new HostMpris(processes);
            var players = players(connection);
            var player = pickPlayer(players, readStatuses(connection, players, host), lastPlayer);
            if (player.isEmpty()) {
                log.warn("No MPRIS media player found on the session bus; cannot send '{}'", button);
                return false;
            }
            send(connection, player.get(), button, host);
            lastPlayer = player.get();
            log.debug("Sent MPRIS '{}' to {}", button, player.get());
        } catch (Throwable e) { // NOSONAR - intentionally broad; media control must never take down the app
            log.error("Unable to send media key '{}' via MPRIS", button, e);
        }
        return true;
    }

    private static void send(DBusConnection connection, String player, VolumeButton button, HostMpris host) throws Exception {
        try {
            var target = connection.getRemoteObject(player, MPRIS_PATH, MprisPlayer.class);
            switch (button) {
                case playPause -> target.PlayPause();
                case next -> target.Next();
                case prev -> target.Previous();
                case stop -> target.Stop();
                case mute -> { /* has no MPRIS equivalent */ }
            }
        } catch (DBusExecutionException e) {
            if (!HostMpris.canRetry(e)) {
                throw e;
            }
            host.call(player, switch (button) {
                case playPause -> "PlayPause";
                case next -> "Next";
                case prev -> "Previous";
                case stop -> "Stop";
                case mute -> throw new IllegalArgumentException("mute has no MPRIS equivalent");
            });
        }
    }

    /** The bus names of the players on the session bus. */
    static List<String> players(DBusConnection connection) throws Exception {
        var bus = connection.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus.class);
        return Arrays.stream(bus.ListNames()).filter(n -> n.startsWith(MPRIS_PREFIX)).toList();
    }

    /** The {@code PlaybackStatus} per player; one that hides it is left out. */
    static Map<String, String> readStatuses(DBusConnection connection, List<String> players, HostMpris host) throws InterruptedException {
        var statuses = new HashMap<String, String>();
        var refused = new ArrayList<String>();
        for (var name : players) {
            try {
                var props = connection.getRemoteObject(name, MPRIS_PATH, Properties.class);
                Object status = props.Get(PLAYER_IFACE, "PlaybackStatus");
                statuses.put(name, String.valueOf(status));
            } catch (Exception e) { // NOSONAR - a player that hides PlaybackStatus is left out
                if (HostMpris.canRetry(e)) {
                    refused.add(name);
                } else {
                    log.debug("Could not read PlaybackStatus from {}", name, e);
                }
            }
        }
        if (!refused.isEmpty()) {
            try {
                statuses.putAll(host.statuses(refused));
            } catch (IOException e) {
                log.debug("Could not read PlaybackStatus of {} from the host", refused, e);
            }
        }
        return statuses;
    }

    /** What each player plays; one that hides it is left out. */
    static Map<String, Song> readSongs(DBusConnection connection, List<String> players, HostMpris host) throws InterruptedException {
        var songs = new HashMap<String, Song>();
        var refused = new ArrayList<String>();
        for (var name : players) {
            try {
                Object metadata = connection.getRemoteObject(name, MPRIS_PATH, Properties.class).Get(PLAYER_IFACE, "Metadata");
                if (metadata instanceof Map<?, ?> values) {
                    songs.put(name, song(plain(values.get(TITLE)), plain(values.get(ARTIST))));
                }
            } catch (Exception e) { // NOSONAR - a player that hides its metadata has no song
                if (HostMpris.canRetry(e)) {
                    refused.add(name);
                } else {
                    log.debug("Could not read Metadata from {}", name, e);
                }
            }
        }
        if (!refused.isEmpty()) {
            try {
                songs.putAll(host.songs(refused));
            } catch (IOException e) {
                log.debug("Could not read Metadata of {} from the host", refused, e);
            }
        }
        return songs;
    }

    @Nullable
    private static Object plain(@Nullable Object value) {
        return value instanceof Variant<?> variant ? variant.getValue() : value;
    }

    /** {@code artist} is one name or several. */
    static Song song(@Nullable Object title, @Nullable Object artist) {
        var by = switch (artist) {
            case null -> null;
            case Collection<?> names -> names.stream().map(String::valueOf).filter(StringUtils::isNotBlank).collect(Collectors.joining(", "));
            case Object[] names -> Arrays.stream(names).map(String::valueOf).filter(StringUtils::isNotBlank).collect(Collectors.joining(", "));
            default -> artist.toString();
        };
        return new Song(title == null ? null : StringUtils.trimToNull(title.toString()), StringUtils.trimToNull(by));
    }

    /** Picks the player a key goes to: one that plays, else the {@code last} one used, else a paused one, else the first. */
    static Optional<String> pickPlayer(List<String> players, Map<String, String> statuses, @Nullable String last) {
        return players.stream().filter(p -> "Playing".equals(statuses.get(p))).findFirst()
                      .or(() -> players.stream().filter(p -> p.equals(last)).findFirst())
                      .or(() -> players.stream().filter(p -> "Paused".equals(statuses.get(p))).findFirst())
                      .or(() -> players.stream().findFirst());
    }

    /**
     * Resolve the current user's uid without {@code com.sun.security.auth.module.UnixSystem}, whose JNI
     * library is not reliably present in a native image (#86): the home directory is owned by the uid.
     */
    static long currentUid() {
        try {
            var home = System.getProperty("user.home");
            if (home != null && Files.getAttribute(Path.of(home), "unix:uid") instanceof Integer uid) {
                return uid.longValue();
            }
        } catch (Exception e) { // NOSONAR - any failure falls back to 0
            log.debug("Could not determine uid via file attributes, falling back to 0", e);
        }
        return 0;
    }
}
