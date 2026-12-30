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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

import org.hid4java.HidDevice;
import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.event.Event;

/** A removed panel's handler is stopped, so its worker threads end with it. */
class HandlerStopTest {
    private static final String SERIAL = "stop-test";

    private DeviceCommunicationHandler handler;
    private DeviceScanner scanner;
    private HidDevice device;

    @SuppressWarnings("unchecked")
    private void connect() {
        handler = mock(DeviceCommunicationHandler.class);
        scanner = new DeviceScanner();
        scanner.eventBus = mock(Event.class);
        scanner.trace = mock(LightingTrace.class);
        scanner.deviceCommunicationHandlerFactory = mock(DeviceCommunicationHandlerFactory.class);
        when(scanner.deviceCommunicationHandlerFactory.build(eq(SERIAL), any(), any())).thenReturn(handler);
        device = mock(HidDevice.class);
        when(device.isOpen()).thenReturn(true);
        when(handler.isFor(device)).thenReturn(true);
        scanner.deviceAdded(SERIAL, device, DeviceType.PCPANEL_PRO);
    }

    @Test
    void removingAPanelStopsItsHandler() {
        connect();
        scanner.deviceRemoved(SERIAL, device);

        verify(handler).stopGracefully(anyLong());
        assertNull(scanner.getConnectedDevice(SERIAL));
    }

    @Test
    void aLateRemovalOfAnEarlierConnectionLeavesTheCurrentOneAlone() {
        connect();
        scanner.deviceRemoved(SERIAL, mock(HidDevice.class));

        verify(handler, never()).stopGracefully(anyLong());
        assertTrue(scanner.getConnectedDevice(SERIAL) == handler);
    }

    @Test
    void aFailingEarlierHandlerLeavesItsReplacementAlone() {
        connect();
        scanner.handlerFailed(SERIAL, mock(DeviceCommunicationHandler.class));

        verify(handler, never()).stopGracefully(anyLong());
        assertTrue(scanner.getConnectedDevice(SERIAL) == handler);
    }

    @Test
    void aPanelThatFailsWhileItStaysPluggedInIsOpenedAgain() {
        connect();
        scanner.handlerFailed(SERIAL, handler);
        assertNull(scanner.getConnectedDevice(SERIAL));

        var again = mock(HidDevice.class);
        when(again.getSerialNumber()).thenReturn(SERIAL);
        when(again.isVidPidSerial(DeviceType.PCPANEL_PRO.getVid(), DeviceType.PCPANEL_PRO.getPid(), null)).thenReturn(true);
        when(again.open()).thenReturn(true);
        assertTrue(scanner.awaitsReopening(SERIAL));
        scanner.reopen(List.of(again));

        verify(again).open();
        assertTrue(scanner.getConnectedDevice(SERIAL) == handler);
        assertFalse(scanner.awaitsReopening(SERIAL));
    }

    @Test
    void aPanelThatWasUnpluggedIsNotRetried() {
        connect();
        scanner.handlerFailed(SERIAL, handler); // the read fails before the scan notices it is gone
        scanner.deviceRemoved(SERIAL, device);

        assertFalse(scanner.awaitsReopening(SERIAL));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aDeviceIsNotClosedWhileItsWriterIsStillInsideAWrite() throws Exception {
        var saveService = mock(SaveService.class);
        when(saveService.get()).thenReturn(new Save());
        var hid = mock(HidDevice.class);
        when(hid.getSerialNumber()).thenReturn(SERIAL);
        var inWrite = new CountDownLatch(1);
        var release = new AtomicBoolean();
        when(hid.write(any(byte[].class), anyInt(), any(Byte.class))).thenAnswer(inv -> {
            inWrite.countDown();
            while (!release.get()) {
                LockSupport.parkNanos(1_000_000); // a native write: interrupting the thread does not end it
            }
            return 64;
        });
        var connected = mock(DeviceScanner.class);
        var stuck = new DeviceCommunicationHandler(connected, saveService, mock(LightingTrace.class), mock(Event.class), SERIAL, hid,
                DescriptorFactory.forType(DeviceType.PCPANEL_PRO), Duration.ofMinutes(1));
        when(connected.getConnectedDevice(SERIAL)).thenReturn(stuck);
        stuck.start();
        stuck.sendMessage(new byte[] { 1 });
        try {
            assertTrue(inWrite.await(5, TimeUnit.SECONDS));
            stuck.stopGracefully(100);
            verify(hid, never()).close();
        } finally {
            release.set(true);
        }
        verify(hid, timeout(5_000)).close(); // once the write returned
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
        var handler = new DeviceCommunicationHandler(scanner, saveService, mock(LightingTrace.class), mock(Event.class), SERIAL, device,
                DescriptorFactory.forType(DeviceType.PCPANEL_PRO), Duration.ofMinutes(1));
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
        }).when(scanner).handlerFailed(SERIAL, handler);

        handler.start();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertTrue(stopMillis.get() < 2_000, "stopping took " + stopMillis.get() + " ms");
        assertFalse(interrupted.get());
        verify(device).close();
    }
}
