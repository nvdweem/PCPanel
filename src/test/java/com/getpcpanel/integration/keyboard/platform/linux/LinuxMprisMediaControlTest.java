package com.getpcpanel.integration.keyboard.platform.linux;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.freedesktop.dbus.errors.AccessDenied;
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

    /** HostMpris recognizes a refusal by the class dbus-java makes of the bus error, which it looks up by name. */
    @Test
    void dbusJavaHasAClassForARefusedCall() {
        assertEquals("org.freedesktop.dbus.errors.AccessDenied", AccessDenied.class.getName());
        assertDoesNotThrow(() -> AccessDenied.class.getConstructor(String.class));
    }
}
