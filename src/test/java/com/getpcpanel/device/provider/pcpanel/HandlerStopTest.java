package com.getpcpanel.device.provider.pcpanel;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.hid4java.HidDevice;
import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.event.Event;

/** A removed panel's handler is stopped, so its worker threads end with it. */
class HandlerStopTest {
    private static final String SERIAL = "stop-test";

    @Test
    @SuppressWarnings("unchecked")
    void removingAPanelStopsItsHandler() {
        var handler = mock(DeviceCommunicationHandler.class);
        var scanner = new DeviceScanner();
        scanner.eventBus = mock(Event.class);
        scanner.deviceCommunicationHandlerFactory = mock(DeviceCommunicationHandlerFactory.class);
        when(scanner.deviceCommunicationHandlerFactory.build(eq(SERIAL), any(), any())).thenReturn(handler);
        var device = mock(HidDevice.class);
        when(device.isOpen()).thenReturn(true);

        scanner.deviceAdded(SERIAL, device, DeviceType.PCPANEL_PRO);
        scanner.deviceRemoved(SERIAL, device);

        verify(handler).stopGracefully(anyLong());
        assertNull(scanner.getConnectedDevice(SERIAL));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aReaderStoppingItsOwnHandlerIsNeitherWaitedForNorInterrupted() throws Exception {
        var saveService = mock(SaveService.class);
        when(saveService.get()).thenReturn(new Save());
        var device = mock(HidDevice.class);
        when(device.getSerialNumber()).thenReturn(SERIAL);
        when(device.read(any(byte[].class), anyInt())).thenReturn(-1); // the panel failed
        var scanner = mock(DeviceScanner.class);
        var handler = new DeviceCommunicationHandler(scanner, saveService, mock(Event.class), SERIAL, device,
                DescriptorFactory.forType(DeviceType.PCPANEL_PRO));
        when(scanner.getConnectedDevice(SERIAL)).thenReturn(handler);

        var stopMillis = new AtomicLong(-1);
        var interrupted = new AtomicBoolean(true);
        var done = new CountDownLatch(1);
        doAnswer(inv -> {
            when(scanner.getConnectedDevice(SERIAL)).thenReturn(null);
            var start = System.nanoTime();
            handler.stopGracefully(5_000);
            stopMillis.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            interrupted.set(Thread.currentThread().isInterrupted());
            done.countDown();
            return null;
        }).when(scanner).deviceRemoved(SERIAL, device);

        handler.start();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertTrue(stopMillis.get() < 2_000, "stopping took " + stopMillis.get() + " ms");
        assertFalse(interrupted.get());
        verify(device).close();
    }
}
