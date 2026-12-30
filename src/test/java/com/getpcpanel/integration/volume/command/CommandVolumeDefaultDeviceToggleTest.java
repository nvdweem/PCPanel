package com.getpcpanel.integration.volume.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.util.CdiHelper;

class CommandVolumeDefaultDeviceToggleTest {
    @Test
    void anEmptyListDoesNothing() {
        assertEquals(List.of(), press(new CommandVolumeDefaultDeviceToggle(List.of()), "a", 1));
        assertNull(new CommandVolumeDefaultDeviceToggle(List.of()).getOverlayText());
    }

    @Test
    void startsWithTheFirstDeviceWhenTheCurrentOneIsNotInTheList() {
        assertEquals(List.of("a", "b", "a"), press(new CommandVolumeDefaultDeviceToggle(List.of("a", "b")), "other", 3));
    }

    @Test
    void goesOnFromTheCurrentDevice() {
        assertEquals(List.of("b", "c", "a"), press(new CommandVolumeDefaultDeviceToggle(List.of("a", "b", "c")), "a", 3));
    }

    /** Presses {@code times} with {@code current} as the default device at first; the devices that were made default. */
    private static List<String> press(CommandVolumeDefaultDeviceToggle command, String current, int times) {
        var snd = mock(ISndCtrl.class);
        var player = new AtomicReference<>(current);
        var set = new ArrayList<String>();
        when(snd.getDevicesMap()).thenReturn(Map.of());
        when(snd.defaultPlayer()).thenAnswer(inv -> player.get());
        when(snd.getDevice(any())).thenAnswer(inv -> new AudioDevice(null, inv.getArgument(0), inv.getArgument(0)));
        doAnswer(inv -> {
            player.set(inv.getArgument(0));
            set.add(inv.getArgument(0));
            return null;
        }).when(snd).setDefaultDevice(any());
        try (var cdi = mockStatic(CdiHelper.class)) {
            cdi.when(() -> CdiHelper.getBean(ISndCtrl.class)).thenReturn(snd);
            for (var i = 0; i < times; i++) {
                command.execute();
            }
        }
        return set;
    }
}
