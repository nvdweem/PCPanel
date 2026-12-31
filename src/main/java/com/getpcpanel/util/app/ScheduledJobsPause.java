package com.getpcpanel.util.app;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.scheduler.Scheduler;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.RequiredArgsConstructor;

/**
 * Starts no {@link Scheduled} job once the app is stopping. Quarkus's scheduler itself stops only after every
 * application-scoped bean is destroyed, and a job that runs in between makes new ones, the configuration's included.
 */
@ApplicationScoped
@RequiredArgsConstructor
class ScheduledJobsPause {
    private final Scheduler scheduler;

    void onShutdown(@Observes @Priority(1) ShutdownEvent event) {
        if (scheduler.isStarted()) { // pausing one that isn't throws, which would keep the event from other observers
            scheduler.pause();
        }
    }
}
