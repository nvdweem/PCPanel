package com.getpcpanel.integration.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.media.MediaPlayback.Session;
import com.getpcpanel.integration.media.MediaPlayback.Status;

class MediaPlaybackTest {
    private final List<Session> sessions = List.of(
            new Session("Spotify.exe", Status.paused),
            new Session("308046B0AF4A39CB", Status.playing),
            new Session("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify", Status.stopped));

    @Test
    void playsWhenAnyPlayerPlays() {
        assertEquals(Status.playing, MediaPlayback.status(sessions, List.of()));
        assertEquals("308046B0AF4A39CB", MediaPlayback.current(sessions).app());
    }

    @Test
    void theFirstNamedAppWithAPlayerDecides() {
        assertEquals(Status.paused, MediaPlayback.status(sessions, List.of("vlc.exe", "Spotify.exe")));
        assertEquals(Status.stopped, MediaPlayback.status(List.of(sessions.get(2)), List.of("Spotify.exe")));
    }

    @Test
    void storeAndElectronAppIdsMatchTheirExecutable() {
        var ytm = List.of(new Session("com.squirrel.youtube_music_desktop_app.youtube-music-desktop-app", Status.paused));
        assertEquals(Status.paused, MediaPlayback.status(ytm, List.of("YouTube Music Desktop App.exe")));
    }

    @Test
    void anAppWithoutAPlayerFallsBackToAllPlayers() {
        assertEquals(Status.playing, MediaPlayback.status(sessions, List.of("vlc.exe")));
    }

    @Test
    void pausedBeatsStoppedAndNoPlayersIsUnknown() {
        assertEquals(Status.paused, MediaPlayback.status(List.of(new Session("a", Status.stopped), new Session("b", Status.paused)), List.of()));
        assertNull(MediaPlayback.status(List.of(), List.of("Spotify.exe")));
        assertNull(MediaPlayback.current(List.of()));
    }

    @Test
    void theSongIsThatOfThePlayerThatCounts() {
        var paused = new Session("Spotify.exe", Status.paused, new MediaPlayback.Song("Paused song", "A"));
        var playing = new Session("firefox", Status.playing, new MediaPlayback.Song("Video", null));

        assertEquals("Video", MediaPlayback.song(List.of(paused, playing), List.of()).title());
        assertEquals("Paused song", MediaPlayback.song(List.of(paused, playing), List.of("spotify")).title());
        assertEquals(null, MediaPlayback.song(List.of(), List.of()));
    }
}
