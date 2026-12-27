package com.getpcpanel.profile;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.platform.process.FrontWindowChangedEvent;

import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Bridges window-focus changes into the CDI event bus on Linux: it looks at the focused application every second, and at
 * once when KWin reports another window, and fires {@link WindowFocusChangedEvent} when it changed. Windows fires that
 * event from a native {@code SetWinEventHook} callback.
 */
@Log4j2
@ApplicationScoped
@LinuxBuild
public class LinuxWindowFocusPoller {
    @Inject ISndCtrl sndCtrl;
    @Inject Event<Object> eventBus;

    private String last = "";

    @Scheduled(every = "1s")
    synchronized void poll() {
        var current = sndCtrl.getFocusApplication();
        if (StringUtils.equals(current, last)) {
            return;
        }
        last = current;
        log.trace("Focused application changed to {}", current);
        eventBus.fire(new WindowFocusChangedEvent(current));
    }

    void onFrontWindowChanged(@Observes @Priority(2) FrontWindowChangedEvent event) {
        poll();
    }
}
