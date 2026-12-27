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

    /**
     * One player: its app (an executable name or app id on Windows, the MPRIS bus name's last part on Linux), and what it
     * plays, known while {@link #wantSongs} is called.
     */
    record Session(String app, Status status, @Nullable Song song) {
        public Session(String app, Status status) {
            this(app, status, null);
        }
    }

    /** What a player plays; either is null when it doesn't tell. */
    record Song(@Nullable String title, @Nullable String artist) {
    }

    /** Has what the players play read along for the next minute. */
    default void wantSongs() {
    }

    /** For a preview: waits at most a moment for the first read of what the players play; whether it waited for one. */
    default boolean awaitSongs() {
        return false;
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
        var relevant = relevant(sessions, apps);
        return relevant.isEmpty() ? null : best(relevant);
    }

    /** What is played by the player that {@link #status} goes by. */
    @Nullable
    static Song song(List<Session> sessions, List<String> apps) {
        var current = current(relevant(sessions, apps));
        return current == null ? null : current.song();
    }

    private static List<Session> relevant(List<Session> sessions, List<String> apps) {
        return apps.stream().map(app -> sessions.stream().filter(s -> matches(s.app(), app)).toList()).filter(own -> !own.isEmpty()).findFirst().orElse(sessions);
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
