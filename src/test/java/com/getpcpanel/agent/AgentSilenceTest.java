package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.volume.EverythingElse;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

class AgentSilenceTest {
    private final AudioSession firefox = mock(AudioSession.class);
    private AgentSilence sut;
    private Save save;

    @BeforeEach
    void setUp() {
        when(firefox.matches(any())).thenAnswer(call -> "firefox".equals(call.getArgument(0)));
        when(firefox.deviceId()).thenReturn("speakers");
        save = new Save();
        save.setNewAppsAtDialLevel(true);
        var saves = mock(SaveService.class);
        when(saves.get()).thenReturn(save);
        sut = new AgentSilence();
        sut.saveService = saves;
    }

    @Test
    void aMuteOfASilentAppDidNothing() {
        assertEquals(List.of("there is no sound of libcanberra now, so App mute had nothing to change: it only works on sound that plays"),
                told(mute("libcanberra", null)));
        assertEquals(List.of(), told(mute("firefox", null)));
        assertEquals(List.of(), told(mute("firefox", "speakers")));
        assertEquals(1, told(mute("firefox", "headset")).size());
    }

    @Test
    void aGroupOfAppsIsNotAnApp() {
        assertEquals(List.of(), told(mute(EverythingElse.TOKEN, null)));
    }

    @Test
    void aVolumeOfASilentAppComesLaterIfNewSoundGetsIt() {
        assertEquals(List.of("there is no sound of spotify now; it gets this level when it starts to play"), told(volume("spotify")));
        save.setNewAppsAtDialLevel(false);
        assertEquals(List.of("there is no sound of spotify now, so no volume was set there"), told(volume("spotify")));
        save.setNewAppsAtDialLevelExceptions(List.of("spotify"));
        assertEquals(List.of("there is no sound of spotify now; it gets this level when it starts to play"), told(volume("spotify")));
    }

    private List<String> told(Command command) {
        return sut.of(new Commands(List.of(command), CommandsType.allAtOnce), true, List.of(firefox));
    }

    private static Command mute(String app, String device) {
        return new CommandVolumeProcessMute(Set.of(app), device, MuteType.mute);
    }

    private static Command volume(String app) {
        return new CommandVolumeProcess(List.of(app), "", false, null);
    }
}
