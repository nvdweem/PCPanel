package com.getpcpanel.integration.volume.choose;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AudioApp;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.ISndCtrl.FocusedApp;
import com.getpcpanel.profile.BaseLayerService;

import jakarta.enterprise.inject.Instance;

class FocusedAppOnDialTest {
    private ChooseAppService sut;
    private ChooseTargetSource source;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        sut = new ChooseAppService();
        sut.sndCtrl = mock(ISndCtrl.class);
        sut.devices = mock(DeviceHolder.class);
        sut.baseLayer = mock(BaseLayerService.class);
        source = mock(ChooseTargetSource.class);
        sut.sources = mock(Instance.class);
        when(sut.sources.iterator()).thenAnswer(i -> (Iterator<ChooseTargetSource>) List.of(source).iterator());
        when(sut.devices.getDevice("x")).thenReturn(Optional.of(mock(Device.class)));
        when(sut.sndCtrl.focusedApp()).thenReturn(new FocusedApp(new AudioApp("spotify", "Spotify", true), Set.of("spotify", "com.spotify.Client")));
    }

    private void dialHas(Command... commands) {
        when(sut.baseLayer.effectiveDial(anyString(), any(), anyInt())).thenReturn(new Commands(List.of(commands), CommandsType.allAtOnce));
    }

    @Test
    void isOnTheDialByAnyOfItsNames() {
        dialHas(new CommandVolumeProcess(List.of("firefox", "com.spotify.Client"), "", false, null));
        assertTrue(sut.isFocusedAppOn("x", 1));
        dialHas(new CommandVolumeProcess(List.of("firefox"), "", false, null));
        assertFalse(sut.isFocusedAppOn("x", 1));
        dialHas();
        assertFalse(sut.isFocusedAppOn("x", 1));
    }

    @Test
    void anIntegrationsLevelStandsForTheApp() {
        var channel = mock(ChooseTarget.class);
        when(channel.controlledBy(any())).thenAnswer(i -> i.getArgument(0) instanceof CommandVolumeDevice);
        when(source.levelOf("spotify")).thenReturn(channel);
        dialHas(new CommandVolumeDevice("channel", false, null));
        assertTrue(sut.isFocusedAppOn("x", 1));
        dialHas(new CommandVolumeProcess(List.of("spotify"), "", false, null));
        assertFalse(sut.isFocusedAppOn("x", 1));
    }

    @Test
    void nothingInFrontIsOnNoDial() {
        when(sut.sndCtrl.focusedApp()).thenReturn(null);
        dialHas(new CommandVolumeProcess(List.of("spotify"), "", false, null));
        assertFalse(sut.isFocusedAppOn("x", 1));
    }
}
