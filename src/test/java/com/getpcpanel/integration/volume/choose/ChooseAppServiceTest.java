package com.getpcpanel.integration.volume.choose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.getpcpanel.commands.ButtonFeedbackEvent;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.IconService;
import com.getpcpanel.commands.SoftTakeover;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.integration.volume.choose.ChooseAppService.Options;
import com.getpcpanel.integration.volume.command.ChooseAppMode;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.overlay.PickListOverlay;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Content;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Listener;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.PickList;
import com.getpcpanel.integration.volume.platform.AudioApp;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.util.concurrent.Debouncer;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;

/** One choice, from the button that opens the list to the app on the dial. */
class ChooseAppServiceTest {
    private static final Options OPTIONS = new Options(ChooseAppMode.replace, 10, 1, false, false);

    private ChooseAppService sut;
    private PickList list;
    private Content content;
    private Listener listener;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        sut = new ChooseAppService();
        sut.sndCtrl = mock(ISndCtrl.class);
        sut.devices = mock(DeviceHolder.class);
        sut.save = mock(SaveService.class);
        sut.baseLayer = mock(BaseLayerService.class);
        sut.lists = mock(PickListOverlay.class);
        sut.takeover = mock(SoftTakeover.class);
        sut.debouncer = mock(Debouncer.class);
        sut.eventBus = mock(Event.class);
        sut.sources = mock(Instance.class);
        sut.redirectors = mock(Instance.class);
        sut.icons = mock(IconService.class);
        when(sut.sources.iterator()).thenAnswer(i -> Collections.emptyIterator());
        when(sut.redirectors.stream()).thenAnswer(i -> java.util.stream.Stream.empty());
        var spec = mock(AnalogInputSpec.class);
        when(spec.index()).thenReturn(0);
        when(spec.label()).thenReturn("Knob 1");
        var descriptor = mock(DeviceDescriptor.class);
        when(descriptor.analogInputs()).thenReturn(List.of(spec));
        var device = mock(Device.class);
        when(device.descriptor()).thenReturn(descriptor);
        when(device.getKnobRotation(0)).thenReturn(128);
        when(device.currentProfile()).thenReturn(mock(Profile.class));
        when(sut.devices.getDevice("x")).thenReturn(Optional.of(device));
        when(sut.sndCtrl.audioApps()).thenReturn(List.of(new AudioApp("one", "One", true), new AudioApp("two", "Two", false), new AudioApp("three", "Three", false)));
        when(sut.sndCtrl.sessionRoles()).thenReturn(Map.of());
        when(sut.baseLayer.effectiveDial(anyString(), any(), anyInt()))
                .thenReturn(new Commands(List.of(new CommandVolumeProcess(List.of("two"), "", false, null)), CommandsType.allAtOnce));
        when(sut.baseLayer.setActiveBankDial(anyString(), any(), anyInt(), any())).thenReturn(true);
        list = mock(PickList.class);
        when(sut.lists.open(any(), any())).thenAnswer(i -> {
            content = i.getArgument(0);
            listener = i.getArgument(1);
            return list;
        });
    }

    private void nowControls(String app) {
        var stored = ArgumentCaptor.forClass(Commands.class);
        verify(sut.baseLayer).setActiveBankDial(eq("x"), any(), eq(0), stored.capture());
        assertEquals(List.of(app), ((CommandVolumeProcess) stored.getValue().getCommands().getFirst()).getProcessName());
    }

    @Test
    void theDialMovesAndItsPressChooses() {
        sut.open("x", 0, 0, OPTIONS);
        assertEquals("Choose the app for Knob 1", content.title());
        assertEquals("Turn the dial to move, press it to choose.", content.hint());
        assertEquals(List.of("One", "Two", "Three"), content.rows().stream().map(PickListOverlay.Row::label).toList());
        assertEquals(1, content.highlight());
        assertTrue(content.rows().get(1).marked());

        assertTrue(sut.captureAnalog("x", 0, 255, null));
        verify(list).highlight(2);
        assertTrue(sut.capturePress("x", 0));
        verify(list).close();
        nowControls("three");
        assertTrue(sut.captureRelease("x", 0));
        assertFalse(sut.captureAnalog("x", 0, 10, null), "the dial is a volume again");
    }

    @Test
    void aClickChoosesToo() {
        sut.open("x", 4, 0, OPTIONS);
        assertEquals("Turn Knob 1 to move, press the button again to choose.", content.hint());
        listener.highlighted(0);
        listener.chosen(0);
        nowControls("one");
        assertFalse(sut.capturePress("x", 4));
    }

    @Test
    void closingItChangesNothing() {
        sut.open("x", 0, 0, OPTIONS);
        listener.cancelled();
        listener.chosen(0); // too late
        assertFalse(sut.captureAnalog("x", 0, 255, null));
        verify(sut.baseLayer, never()).setActiveBankDial(any(), any(), anyInt(), any());
    }

    @Test
    void withoutAListTheOverlayNamesTheApp() {
        sut.open("x", 0, 0, OPTIONS);
        listener.unavailable();
        verify(sut.eventBus).fire(argThat(event -> event instanceof ButtonFeedbackEvent told && "Two".equals(told.text())));
        clearInvocations(sut.eventBus);
        sut.captureAnalog("x", 0, 255, null);
        verify(sut.eventBus).fire(argThat(event -> event instanceof ButtonFeedbackEvent told && "Three".equals(told.text())));
        sut.capturePress("x", 0);
        nowControls("three");
    }
}
