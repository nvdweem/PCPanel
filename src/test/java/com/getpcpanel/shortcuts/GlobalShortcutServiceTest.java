package com.getpcpanel.shortcuts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.CommandDispatcher;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.PCPanelControlEvent.Source;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.InputCapture;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.integration.program.command.CommandRun;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.shortcuts.dto.ShortcutStateDto;
import com.getpcpanel.util.concurrent.Debouncer;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;

class GlobalShortcutServiceTest {
    private static final Commands DOWN = commands(VolumeButton.playPause);
    private static final Commands UP = commands(VolumeButton.next);
    private static final Commands OTHER = commands(VolumeButton.prev);

    private final Save save = new Save();
    private final List<PCPanelControlEvent> ran = new ArrayList<>();
    private final List<ShortcutPressEvent> presses = new ArrayList<>();
    private FakeKeys keys;
    private InputCapture capture;
    private DeviceHolder devices;
    private GlobalShortcutService sut;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ran.clear();
        presses.clear();
        save.setShortcuts(List.of());
        keys = new FakeKeys();
        capture = mock(InputCapture.class);
        devices = mock(DeviceHolder.class);
        connect("one", "two");
        sut = new GlobalShortcutService();
        sut.save = mock(SaveService.class);
        when(sut.save.get()).thenReturn(save);
        sut.dispatcher = mock(CommandDispatcher.class);
        when(sut.dispatcher.run(any())).thenAnswer(call -> {
            ran.add(call.getArgument(0));
            return CompletableFuture.completedFuture(null);
        });
        sut.devices = devices;
        sut.debouncer = mock(Debouncer.class);
        sut.presses = mock(Event.class);
        org.mockito.Mockito.doAnswer(call -> presses.add(call.getArgument(0))).when(sut.presses).fire(any());
        sut.platform = instance(keys);
        sut.captures = instance(capture);
    }

    @SuppressWarnings("unchecked")
    private static <T> Instance<T> instance(T bean) {
        Instance<T> result = mock(Instance.class);
        when(result.isResolvable()).thenReturn(true);
        when(result.get()).thenReturn(bean);
        when(result.stream()).thenAnswer(call -> Stream.of(bean));
        when(result.iterator()).thenAnswer(call -> List.of(bean).iterator());
        org.mockito.Mockito.doAnswer(call -> {
            call.<java.util.function.Consumer<T>>getArgument(0).accept(bean);
            return null;
        }).when(result).forEach(any());
        return result;
    }

    private void connect(String... serials) {
        var connected = Arrays.stream(serials).map(serial -> {
            var device = mock(Device.class);
            when(device.getSerialNumber()).thenReturn(serial);
            return device;
        }).toList();
        when(devices.all()).thenReturn(connected);
        when(devices.getDevice(anyString())).thenAnswer(call -> connected.stream().filter(device -> device.getSerialNumber().equals(call.getArgument(0))).findFirst());
    }

    private static Commands commands(VolumeButton button) {
        return new Commands(List.of(new CommandMedia(button, List.of(), false)), CommandsType.allAtOnce);
    }

    private static GlobalShortcut shortcut(String id, String keys, String device) {
        return new GlobalShortcut(id, keys, DOWN, UP, device);
    }

    @Test
    void tellsTheDesktopWhatAShortcutDoesWithoutWhatCanBeAPassword() {
        var run = new Commands(List.of(new CommandRun("backup.sh --password hunter2")), CommandsType.allAtOnce);
        assertEquals("Run backup.sh", GlobalShortcutService.name(new GlobalShortcut("a", "Ctrl+Alt+K", null, run, null)));
        assertEquals("PCPanel shortcut", GlobalShortcutService.name(new GlobalShortcut("a", "Ctrl+Alt+K", null, null, null)));
    }

    private void save(GlobalShortcut... shortcuts) {
        save.setShortcuts(List.of(shortcuts));
        sut.onSave(new SaveEvent(save, false));
    }

    private void assertRan(Object... commandsAndSources) {
        var expected = new ArrayList<>();
        ran.forEach(event -> {
            expected.add(event.cmd());
            expected.add(event.source());
        });
        assertEquals(Arrays.asList(commandsAndSources), expected);
    }

    @Test
    void aHeldKeyRunsBothSidesOnce() {
        save(shortcut("a", "Ctrl+Alt+K", null));
        sut.pressed("a");
        sut.pressed("a");
        sut.released("a");
        sut.released("a");
        assertRan(DOWN, Source.PRESS, UP, Source.RELEASE);
        assertEquals(List.of(new ShortcutPressEvent("one", true), new ShortcutPressEvent("one", false)), presses);
    }

    @Test
    void theReleaseIsTheOneOfThePress() {
        save(shortcut("a", "Ctrl+Alt+K", null));
        sut.pressed("a");
        save(new GlobalShortcut("a", "Ctrl+Alt+K", OTHER, OTHER, "two"));
        sut.released("a");
        assertRan(DOWN, Source.PRESS, UP, Source.RELEASE);
        assertEquals("one", ran.getLast().serialNum());
    }

    @Test
    void aShortcutThatGoesAwayWhileHeldIsReleased() {
        save(shortcut("a", "Ctrl+Alt+K", null), shortcut("b", "Ctrl+Alt+L", null), shortcut("c", "Ctrl+Alt+M", null));
        sut.pressed("a");
        sut.pressed("b");
        sut.pressed("c");
        save(shortcut("a", "Ctrl+Alt+K", null), shortcut("b", "Ctrl+Alt+N", null));
        assertRan(DOWN, Source.PRESS, DOWN, Source.PRESS, DOWN, Source.PRESS, UP, Source.RELEASE, UP, Source.RELEASE);
        sut.released("a");
        assertEquals(6, ran.size());
    }

    @Test
    void closingReleasesWhatIsHeld() {
        save(shortcut("a", "Ctrl+Alt+K", null));
        sut.pressed("a");
        sut.onShutdown(new ShutdownEvent());
        assertRan(DOWN, Source.PRESS, UP, Source.RELEASE);
    }

    @Test
    void nothingRunsWhileKeysAreRecorded() {
        save(shortcut("a", "Ctrl+Alt+K", null));
        sut.pressed("a");
        sut.recording(true);
        assertTrue(keys.paused);
        assertRan(DOWN, Source.PRESS, UP, Source.RELEASE);
        sut.pressed("a");
        sut.recording(false);
        assertEquals(2, ran.size());
        sut.pressed("a");
        assertEquals(3, ran.size());
    }

    @Test
    void isForTheChosenDeviceElseTheOneUsedLast() {
        save(shortcut("a", "Ctrl+Alt+K", ""), shortcut("b", "Ctrl+Alt+L", "elsewhere"));
        sut.onButton(new ButtonPressEvent("two", 1, true));
        sut.pressed("a");
        sut.pressed("b");
        assertEquals(List.of("two", "elsewhere"), ran.stream().map(PCPanelControlEvent::serialNum).toList());
        sut.released("a");
        connect("one");
        sut.pressed("a");
        assertEquals("one", ran.getLast().serialNum());
    }

    @Test
    void worksWithoutADevice() {
        connect();
        save(shortcut("a", "Ctrl+Alt+K", null));
        sut.pressed("a");
        assertEquals("", ran.getFirst().serialNum());
    }

    @Test
    void whatTookOverTheControlsGetsThePress() {
        save(shortcut("a", "Ctrl+Alt+K", null));
        when(capture.capturePress(anyString(), anyInt())).thenReturn(true);
        sut.pressed("a");
        when(capture.capturePress(anyString(), anyInt())).thenReturn(false);
        sut.released("a");
        assertTrue(ran.isEmpty());
        org.mockito.Mockito.verify(capture).captureRelease("one", PCPanelControlEvent.SHORTCUT);
    }

    @Test
    void asksTheSystemOnlyForWhatCanWork() {
        save(shortcut("a", "Ctrl+Alt+K", null), shortcut("b", "alt+ctrl+k", null), shortcut("c", "K", null), shortcut("d", null, null));
        assertEquals(List.of("a"), keys.applied.getLast().stream().map(ShortcutKeys.Wanted::id).toList());
        assertEquals(List.of(new ShortcutStateDto("b", ShortcutStatus.DUPLICATE, null), new ShortcutStateDto("c", ShortcutStatus.INCOMPLETE, null),
                new ShortcutStateDto("d", ShortcutStatus.INCOMPLETE, null), new ShortcutStateDto("a", ShortcutStatus.TAKEN, null)), sut.states().states());
        sut.onSave(new SaveEvent(save, false));
        assertEquals(1, keys.applied.size(), "nothing changed");
    }

    @Test
    void modifiersAloneNeverGoToTheSystemAndNeedAnotherKeyWhereNothingSeesThem() {
        save(shortcut("a", "Ctrl+Alt", ""), shortcut("b", "Ctrl+Alt+K", ""));
        assertEquals(List.of("b"), keys.applied.getLast().stream().map(ShortcutKeys.Wanted::id).toList());
        assertEquals(ShortcutStatus.NEEDS_KEY, sut.states().states().getFirst().status());
    }

    @Test
    void modifiersAloneAreLookedAt() {
        keys.modifiers = mock(ModifierKeys.class);
        save(shortcut("a", "Ctrl+Alt", ""));
        assertEquals(List.of(), keys.applied.getLast());
        assertEquals(List.of(new ShortcutStateDto("a", ShortcutStatus.ACTIVE, null)), sut.states().states());
        verify(keys.modifiers, timeout(60_000).atLeastOnce()).held();
        sut.close();
    }

    private static final class FakeKeys implements ShortcutKeys {
        final List<List<Wanted>> applied = new ArrayList<>();
        boolean paused;
        ModifierKeys modifiers;

        @Override
        public ModifierKeys modifierKeys() {
            return modifiers;
        }

        @Override
        public void apply(List<Wanted> wanted, Listener listener) {
            applied.add(wanted);
        }

        @Override
        public State state(String id) {
            return State.TAKEN;
        }

        @Override
        public void pause(boolean on) {
            paused = on;
        }

        @Override
        public void close() {
            // nothing to close
        }
    }
}
