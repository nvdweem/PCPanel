package com.getpcpanel.sleepdetection;

import static com.getpcpanel.sleepdetection.SystemEventType.displayOn;
import static com.getpcpanel.sleepdetection.SystemEventType.goingToSuspend;
import static com.getpcpanel.sleepdetection.SystemEventType.resumedFromSuspend;
import static com.getpcpanel.sleepdetection.SystemEventType.wokeWithDisplaysOff;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MacWakeDisplaysTest {
    private List<SystemEventType> delivered;
    private AtomicBoolean asleep;
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> future;
    private Runnable check;
    private MacWakeDisplays displays;

    @BeforeEach
    void setUp() {
        delivered = new ArrayList<>();
        asleep = new AtomicBoolean();
        check = null;
        scheduler = mock(ScheduledExecutorService.class);
        future = mock(ScheduledFuture.class);
        doAnswer(inv -> {
            check = inv.getArgument(0);
            return future;
        }).when(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any(TimeUnit.class));
        displays = new MacWakeDisplays(delivered::add, asleep::get, scheduler);
    }

    @Test
    void aWakeWithADisplayOnRelights() {
        displays.deliver(goingToSuspend);
        displays.deliver(resumedFromSuspend);
        assertEquals(List.of(goingToSuspend, resumedFromSuspend), delivered);
        assertNull(check);
    }

    @Test
    void aMaintenanceWakeWaitsForADisplayToComeOn() {
        asleep.set(true);
        displays.deliver(goingToSuspend);
        displays.deliver(resumedFromSuspend);
        check.run(); // still dark
        displays.deliver(resumedFromSuspend); // the next maintenance wake keeps the one check
        check.run();
        asleep.set(false); // the user wakes the Mac
        check.run();
        check.run(); // already reported
        assertEquals(List.of(goingToSuspend, wokeWithDisplaysOff, wokeWithDisplaysOff, displayOn), delivered);
        verify(scheduler, times(1)).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any(TimeUnit.class));
        verify(future).cancel(false);
    }

    @Test
    void aFailingDisplayCheckRelightsAsWithoutIt() {
        displays = new MacWakeDisplays(delivered::add, () -> {
            throw new IllegalStateException("no WindowServer");
        }, scheduler);
        displays.deliver(resumedFromSuspend);
        assertEquals(List.of(resumedFromSuspend), delivered);
    }
}
