package dev.niels.discord.impl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.lang3.SystemUtils;

import javax.annotation.Nullable;

/** Opens the first reachable Discord IPC endpoint for the current OS. */
final class DiscordIpcConnections {
    private DiscordIpcConnections() {
    }

    /** Probes the platform's Discord IPC endpoints (pipe/socket indices 0-9) and returns the first that opens, or null. */
    @Nullable
    static DiscordIpcConnection open() {
        return SystemUtils.IS_OS_WINDOWS
                ? WindowsPipeConnection.openFirstAvailable()
                : UnixSocketConnection.openFirstAvailable();
    }

    /** A path a Discord socket may be at, and the runtime or temp directory it was looked for in. */
    record Candidate(Path base, Path socket) {
    }

    /**
     * Candidate Unix sockets in probe order: each runtime/temp base, plus the Flatpak and snap app
     * sub-directories where a sandboxed Discord places its socket, crossed with indices 0-9.
     */
    static List<Candidate> unixSocketCandidates() {
        var bases = new ArrayList<String>();
        for (var env : List.of("XDG_RUNTIME_DIR", "TMPDIR", "TMP", "TEMP")) {
            var v = System.getenv(env);
            if (v != null && !v.isBlank()) {
                bases.add(v);
            }
        }
        bases.add("/tmp");
        bases.add("/var/tmp");
        var subdirs = List.of("", "app/com.discordapp.Discord/", "snap.discord/", "snap.discord-canary/");
        var out = new ArrayList<Candidate>();
        for (var base : bases) {
            for (var sub : subdirs) {
                for (var i = 0; i < 10; i++) {
                    out.add(new Candidate(Path.of(base), Path.of(base, sub + "discord-ipc-" + i)));
                }
            }
        }
        return out;
    }

    /**
     * Whether the socket and every directory between it and its base belong to {@code user}. Anyone can create these
     * names in {@code /tmp}, and whoever listens there is sent the user's access token. A link has to be the user's as
     * well as what it points to, since its owner can point it elsewhere after this check.
     */
    static boolean ownedBy(Candidate candidate, UserPrincipal user) {
        try {
            for (var path = candidate.socket(); path != null && !path.equals(candidate.base()); path = path.getParent()) {
                if (!user.equals(Files.getOwner(path, LinkOption.NOFOLLOW_LINKS)) || !user.equals(Files.getOwner(path))) {
                    return false;
                }
            }
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            return false;
        }
    }
}
