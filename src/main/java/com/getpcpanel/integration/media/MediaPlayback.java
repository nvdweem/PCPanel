package com.getpcpanel.integration.media;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.util.ExeNames;

/**
 * What the system's media players report: per player whether it plays, is paused or stopped (Windows media sessions,
 * MPRIS on Linux). {@link #sessions()} returns what was last read and never blocks; the platform reads it on its own
 * thread, from the first call on.
 */
public interface MediaPlayback {
    enum Status {
        playing, paused, stopped
    }

    /** One player: its app (an executable name or app id on Windows, the MPRIS bus name's last part on Linux). */
    record Session(String app, Status status) {
    }

    List<Session> sessions();

    /** Starts the reading if nothing asked before, and waits for the first answer, at most a few seconds. */
    default void awaitFirstRead() {
    }

    /**
     * The status that matters for {@code apps}, an ordered preference of executables: the status of the first that has a
     * session; with none of them (or no apps), playing if any player plays, else paused, else stopped. Null without
     * players.
     */
    @Nullable
    static Status status(List<Session> sessions, List<String> apps) {
        for (var app : apps) {
            var own = sessions.stream().filter(s -> matches(s.app(), app)).toList();
            if (!own.isEmpty()) {
                return best(own);
            }
        }
        return sessions.isEmpty() ? null : best(sessions);
    }

    /** The session {@link #status} goes by when no app is asked for: the first that plays, else the first. */
    @Nullable
    static Session current(List<Session> sessions) {
        return sessions.stream().filter(s -> s.status() == Status.playing).findFirst()
                       .orElse(sessions.isEmpty() ? null : sessions.getFirst());
    }

    private static Status best(List<Session> sessions) {
        if (sessions.stream().anyMatch(s -> s.status() == Status.playing)) {
            return Status.playing;
        }
        return sessions.stream().anyMatch(s -> s.status() == Status.paused) ? Status.paused : Status.stopped;
    }

    /**
     * Whether session app {@code app} (e.g. {@code Spotify.exe}, {@code SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify},
     * {@code com.squirrel.youtube_music_desktop_app.youtube-music-desktop-app}) is executable {@code exe}: the same app,
     * or its letters and digits hold the executable's.
     */
    private static boolean matches(String app, String exe) {
        var stem = letters(ExeNames.stem(exe));
        return ExeNames.sameApp(app, exe) || (!stem.isEmpty() && letters(app).contains(stem));
    }

    private static String letters(String text) {
        return text.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
