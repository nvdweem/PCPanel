package com.getpcpanel.integration.keyboard.platform.linux;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.freedesktop.dbus.errors.AccessDenied;
import com.getpcpanel.integration.media.MediaPlayback.Song;

import org.junit.jupiter.api.Test;

class LinuxMprisMediaControlTest {
    private static final String FIREFOX = "org.mpris.MediaPlayer2.firefox.instance_1_156";
    private static final String SPOTIFY = "org.mpris.MediaPlayer2.spotify";
    private static final List<String> BOTH = List.of(FIREFOX, SPOTIFY);

    @Test
    void picksThePlayingPlayerThenTheLastUsedThenAPausedOne() {
        assertEquals(Optional.of(SPOTIFY), LinuxMprisMediaControl.pickPlayer(BOTH, Map.of(FIREFOX, "Paused", SPOTIFY, "Playing"), FIREFOX));
        assertEquals(Optional.of(SPOTIFY), LinuxMprisMediaControl.pickPlayer(BOTH, Map.of(FIREFOX, "Paused", SPOTIFY, "Paused"), SPOTIFY));
        assertEquals(Optional.of(SPOTIFY), LinuxMprisMediaControl.pickPlayer(BOTH, Map.of(FIREFOX, "Stopped", SPOTIFY, "Paused"), null));
        assertEquals(Optional.of(FIREFOX), LinuxMprisMediaControl.pickPlayer(BOTH, Map.of(), "org.mpris.MediaPlayer2.gone"));
        assertEquals(Optional.empty(), LinuxMprisMediaControl.pickPlayer(List.of(), Map.of(), SPOTIFY));
    }

    @Test
    void readsTheStatusesDbusSendPrints() {
        assertEquals(Map.of(SPOTIFY, "Playing", FIREFOX, "Paused"), HostMpris.parseStatuses(List.of(
                SPOTIFY + "    variant       Playing",
                FIREFOX + "    variant       Paused",
                "org.mpris.MediaPlayer2.gone ")));
    }

    @Test
    void readsTheSongsDbusSendPrints() {
        var printed = """
                @org.mpris.MediaPlayer2.spotify
                method return time=1766836800.1 sender=:1.99 -> destination=:1.100 serial=5 reply_serial=2
                   variant       array [
                         dict entry(
                            string "mpris:trackid"
                            variant                string "/com/spotify/track/1"
                         )
                         dict entry(
                            string "mpris:length"
                            variant                uint64 210000000
                         )
                         dict entry(
                            string "xesam:artist"
                            variant                array [
                                  string "One"
                                  string "Two"
                               ]
                         )
                         dict entry(
                            string "xesam:title"
                            variant                string "A "quoted" song"
                         )
                      ]
                @org.mpris.MediaPlayer2.firefox.instance_1_156
                """;
        assertEquals(Map.of(SPOTIFY, new Song("A \"quoted\" song", "One, Two"), FIREFOX, new Song(null, null)), HostMpris.parseSongs(printed.lines().toList()));
    }

    @Test
    void anArtistIsOneNameOrSeveral() {
        assertEquals(new Song("T", "A, B"), LinuxMprisMediaControl.song("T", List.of("A", "", "B")));
        assertEquals(new Song("T", "A"), LinuxMprisMediaControl.song("T", new String[] { "A" }));
        assertEquals(new Song(null, null), LinuxMprisMediaControl.song(" ", null));
    }

    /** HostMpris recognizes a refusal by the class dbus-java makes of the bus error, which it looks up by name. */
    @Test
    void dbusJavaHasAClassForARefusedCall() {
        assertEquals("org.freedesktop.dbus.errors.AccessDenied", AccessDenied.class.getName());
        assertDoesNotThrow(() -> AccessDenied.class.getConstructor(String.class));
    }
}
