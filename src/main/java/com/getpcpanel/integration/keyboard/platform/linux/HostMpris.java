package com.getpcpanel.integration.keyboard.platform.linux;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.freedesktop.dbus.errors.AccessDenied;

import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;

import lombok.RequiredArgsConstructor;

/**
 * Talks to MPRIS players with the host's {@code dbus-send}. A snap's AppArmor profile (Spotify and Firefox on Ubuntu)
 * takes MPRIS calls from unconfined programs only, so the bus refuses the ones PCPanel makes from its Flatpak sandbox;
 * a program started on the host is unconfined.
 */
@RequiredArgsConstructor
final class HostMpris {
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    /** Prints a line per player given as argument: its bus name, then what dbus-send read (nothing when it failed). */
    private static final String STATUS_SCRIPT = "for p; do echo \"$p $(dbus-send --session --print-reply=literal --reply-timeout=500 --dest=\"$p\" "
            + LinuxMprisMediaControl.MPRIS_PATH + " org.freedesktop.DBus.Properties.Get string:" + LinuxMprisMediaControl.PLAYER_IFACE
            + " string:PlaybackStatus 2>/dev/null)\"; done";

    private final ProcessHelper processes;

    /** Whether a call that failed with {@code e} can be made from the host instead: the bus refused it to our sandbox. */
    static boolean canRetry(Throwable e) {
        return FlatpakHost.inSandbox() && e instanceof AccessDenied;
    }

    /** The {@code PlaybackStatus} of each of {@code players} (bus names) that tells it. */
    Map<String, String> statuses(List<String> players) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("sh", "-c", STATUS_SCRIPT, "sh"));
        command.addAll(players);
        return parseStatuses(processes.run(TIMEOUT, FlatpakHost.command(command.toArray(String[]::new))).stdout());
    }

    /** Reads lines such as {@code org.mpris.MediaPlayer2.spotify    variant       Playing}. */
    static Map<String, String> parseStatuses(List<String> lines) {
        var statuses = new HashMap<String, String>();
        for (var line : lines) {
            var parts = StringUtils.split(line);
            if (parts.length == 3 && "variant".equals(parts[1])) {
                statuses.put(parts[0], parts[2]);
            }
        }
        return statuses;
    }

    /** Calls the player method {@code member}, such as {@code PlayPause}. */
    void call(String player, String member) throws IOException, InterruptedException {
        var result = processes.run(TIMEOUT, FlatpakHost.command("dbus-send", "--session", "--print-reply=literal", "--reply-timeout=2000",
                "--dest=" + player, LinuxMprisMediaControl.MPRIS_PATH, LinuxMprisMediaControl.PLAYER_IFACE + "." + member));
        if (!result.succeeded()) {
            throw new IOException("dbus-send on the host " + (result.timedOut() ? "timed out" : "failed: " + String.join(" ", result.stderr())));
        }
    }
}
