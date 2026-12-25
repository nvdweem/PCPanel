package com.getpcpanel.commands;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.profile.WindowFocusChangedEvent;
import com.getpcpanel.util.concurrent.AppThreads;
import com.getpcpanel.util.concurrent.ReconnectOnUse;

import io.quarkus.arc.All;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Connects an integration as soon as its app comes to the front, which a freshly started app does by itself, instead of
 * on its next scheduled check. An app shows its window before it accepts connections, so it is tried a few times;
 * a connected integration ignores the request.
 */
@Log4j2
@ApplicationScoped
public class IntegrationAppWatcher {
    static final int ATTEMPTS = 6;
    private static final long FIRST_MILLIS = 1_000;
    /** Just past the time in which {@link ReconnectOnUse} ignores another request. */
    private static final long NEXT_MILLIS = ReconnectOnUse.DEFAULT_COOLDOWN_MS + 100;

    private final List<IntegrationConnection> connections;
    private final Set<IntegrationConnection> trying = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(AppThreads.factory("integration-app-watcher", true));

    @Inject
    public IntegrationAppWatcher(@All List<IntegrationConnection> connections) {
        this.connections = List.copyOf(connections);
    }

    void onFocus(@Observes WindowFocusChangedEvent event) {
        if (StringUtils.isBlank(event.application())) {
            return;
        }
        var app = StringUtils.removeEnd(FilenameUtils.getName(event.application()).toLowerCase(Locale.ROOT), ".exe");
        for (var connection : connections) {
            if (connection.appNames().contains(app) && trying.add(connection)) {
                schedule(() -> attempt(connection, ATTEMPTS), FIRST_MILLIS);
            }
        }
    }

    private void attempt(IntegrationConnection connection, int left) {
        connection.onUsed();
        if (left > 1) {
            schedule(() -> attempt(connection, left - 1), NEXT_MILLIS);
        } else {
            trying.remove(connection);
        }
    }

    void schedule(Runnable task, long millis) {
        try {
            timer.schedule(task, millis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("Not connecting to an app any more, closing down");
        }
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
    }
}
