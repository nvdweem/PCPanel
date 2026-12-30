package com.getpcpanel.device.provider.pcpanel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.hid4java.HidDevice;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.event.Event;

/** The setting that ignores small changes of a control. */
class SmallChangeFilterTest {
    @Test
    void ignoresSmallChangesButReachesBothEnds() {
        assertEquals(List.of(100, 110, 250, 255, 5, 0), sent(100, 103, 110, 250, 253, 255, 254, 5, 3, 0, 2));
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> sent(int... readings) {
        var save = new Save();
        save.setSendOnlyIfDelta(5);
        var saveService = mock(SaveService.class);
        when(saveService.get()).thenReturn(save);
        var values = new ArrayList<Integer>();
        Event<Object> events = mock(Event.class);
        doAnswer(inv -> values.add(((KnobRotateEvent) inv.getArgument(0)).value())).when(events).fire(any());
        var handler = new DeviceCommunicationHandler(mock(DeviceScanner.class), saveService, mock(LightingTrace.class), events, "serial",
                mock(HidDevice.class), DescriptorFactory.forType(DeviceType.PCPANEL_PRO), Duration.ZERO);
        for (var reading : readings) {
            handler.interpretInputData(false, new byte[] { 1, 0, (byte) reading });
        }
        return values;
    }
}
