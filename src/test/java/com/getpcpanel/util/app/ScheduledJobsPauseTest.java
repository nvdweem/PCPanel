package com.getpcpanel.util.app;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.scheduler.Scheduler;

class ScheduledJobsPauseTest {
    @Test
    void noJobStartsOnceTheAppIsStopping() {
        var scheduler = mock(Scheduler.class);
        when(scheduler.isStarted()).thenReturn(true);

        new ScheduledJobsPause(scheduler).onShutdown(new ShutdownEvent());

        verify(scheduler).pause();
    }

    @Test
    void aSchedulerThatNeverStartedIsLeftAlone() {
        var scheduler = mock(Scheduler.class);

        new ScheduledJobsPause(scheduler).onShutdown(new ShutdownEvent());

        verify(scheduler, never()).pause();
    }
}
