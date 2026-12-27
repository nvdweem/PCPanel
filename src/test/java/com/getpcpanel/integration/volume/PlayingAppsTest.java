package com.getpcpanel.integration.volume;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.PlaybackGate;

import jakarta.enterprise.inject.Instance;

class PlayingAppsTest {
    @SuppressWarnings("unchecked")
    private static <T> Instance<T> instance(T bean) {
        Instance<T> instance = Mockito.mock(Instance.class);
        Mockito.when(instance.get()).thenReturn(bean);
        return instance;
    }

    @Test
    void anAppPlaysUntilASecondAfterItsLastSound() {
        var sounding = new boolean[] { true };
        var playing = Mockito.mock(PlaybackGate.Playing.class);
        Mockito.when(playing.any(Mockito.any())).thenAnswer(i -> sounding[0] && i.<Collection<String>>getArgument(0).contains("Spotify.exe"));
        var snd = Mockito.mock(ISndCtrl.class);
        Mockito.when(snd.getAllSessions()).thenReturn(List.of(
                new AudioSession(null, 1, new File("apps", "Spotify.exe"), "Spotify", null, 1, false),
                new AudioSession(null, 2, new File("apps", "Discord.exe"), "Discord", null, 1, false)));
        var apps = new PlayingApps();
        apps.gates = instance((PlaybackGate) () -> playing);
        apps.sndCtrl = instance(snd);

        assertEquals(Set.of("spotify"), apps.read(1_000));
        sounding[0] = false;
        assertEquals(Set.of("spotify"), apps.read(1_000 + PlayingApps.HOLD_MS));
        assertEquals(Set.of(), apps.read(1_001 + PlayingApps.HOLD_MS));
    }
}
