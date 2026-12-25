package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.profile.WindowFocusChangedEvent;

class IntegrationAppWatcherTest {
    private static final class Obs implements IntegrationConnection {
        private int asked;

        @Override
        public boolean owns(Command command) {
            return false;
        }

        @Override
        public void onUsed() {
            asked++;
        }

        @Override
        public Set<String> appNames() {
            return Set.of("obs64");
        }
    }

    private final Obs obs = new Obs();
    private final Queue<Runnable> scheduled = new ArrayDeque<>();
    private final IntegrationAppWatcher watcher = new IntegrationAppWatcher(List.of(obs)) {
        @Override
        void schedule(Runnable task, long millis) {
            scheduled.add(task);
        }
    };

    @Test
    void anAppThatComesToTheFrontIsTriedAFewTimes() {
        watcher.onFocus(new WindowFocusChangedEvent("C:\\Program Files\\obs-studio\\bin\\64bit\\OBS64.exe"));
        watcher.onFocus(new WindowFocusChangedEvent("C:\\obs64.exe")); // the tries are already under way
        while (!scheduled.isEmpty()) {
            scheduled.remove().run();
        }
        assertEquals(IntegrationAppWatcher.ATTEMPTS, obs.asked);

        watcher.onFocus(new WindowFocusChangedEvent("obs64"));
        assertEquals(1, scheduled.size(), "and again the next time");
        scheduled.clear();
    }

    @Test
    void anotherAppConnectsNothing() {
        watcher.onFocus(new WindowFocusChangedEvent("C:\\chrome.exe"));
        watcher.onFocus(new WindowFocusChangedEvent(null));
        assertEquals(0, scheduled.size());
    }
}
