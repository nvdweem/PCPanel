package com.getpcpanel.integration.volume;

import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

import java.io.File;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.AudioSessionEvent;
import com.getpcpanel.integration.volume.platform.EventType;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.MuteType;

class MutedAtZeroTest {
    private static final List<String> SOURCE = List.of("Spotify.exe");
    private static final Set<String> SPOTIFY = Set.of("Spotify.exe");
    private static final AudioSession SESSION = new AudioSession(null, 1, new File("Spotify.exe"), "Spotify", null, 1f, true);

    private ISndCtrl snd;
    private MutedAtZero sut;

    @BeforeEach
    void setUp() {
        snd = mock(ISndCtrl.class);
        sut = new MutedAtZero();
        sut.sndCtrl = snd;
    }

    private void appStarts() {
        clearInvocations(snd);
        sut.onSession(new AudioSessionEvent(SESSION, EventType.ADDED));
    }

    @Test
    void anAppRaisedWhileItWasSilentIsUnmutedOnceWhenItPlaysAgain() {
        sut.set(SOURCE, SPOTIFY, "", true);
        sut.set(SOURCE, SPOTIFY, "", false);
        appStarts();
        verify(snd).muteProcesses(SPOTIFY, "", MuteType.unmute);
        appStarts();
        verify(snd, never()).muteProcesses(any(), any(), any());
    }

    @Test
    void anAppStillAtZeroStaysMuted() {
        sut.set(SOURCE, SPOTIFY, "", true);
        appStarts();
        verify(snd, never()).muteProcesses(any(), any(), any());
    }

    @Test
    void anAppUnmutedWhilePlayingKeepsAMuteSetLater() {
        when(snd.getAllSessions()).thenReturn(List.of(SESSION));
        sut.set(SOURCE, SPOTIFY, "", true);
        sut.set(SOURCE, SPOTIFY, "", false);
        appStarts();
        verify(snd, never()).muteProcesses(any(), any(), any());
    }

    @Test
    void anAppThatLeftItsGroupIsReleasedWithTheGroup() {
        sut.set("group", SPOTIFY, "", true);
        sut.set("group", Set.of("chrome.exe"), "", false);
        appStarts();
        verify(snd).muteProcesses(SPOTIFY, "", MuteType.unmute);
    }

    @Test
    void aPlayingAppThatLeftItsGroupIsUnmutedWithTheGroup() {
        when(snd.getAllSessions()).thenReturn(List.of(SESSION));
        sut.set("group", SPOTIFY, "", true);
        sut.set("group", Set.of("chrome.exe"), "", false);
        verify(snd).muteProcesses(SPOTIFY, "", MuteType.unmute);
    }

    @Test
    void aFocusedAppIsKnownByThePathOfItsProgram() {
        var path = "C:\\Apps\\Spotify.exe";
        sut.set(path, Set.of(path), null, true);
        sut.set(path, Set.of(path), null, false);
        appStarts();
        verify(snd).muteProcesses(SPOTIFY, null, MuteType.unmute);
    }
}
