package com.getpcpanel.integration.keyboard.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.getpcpanel.shortcuts.KeyCombo;
import com.getpcpanel.shortcuts.ShortcutKeys.Listener;
import com.getpcpanel.shortcuts.ShortcutKeys.Wanted;
import com.getpcpanel.shortcuts.ShortcutStatus;

/** Registers keys nobody has, and has Windows' message for them sent instead of pressing them. */
@EnabledOnOs(OS.WINDOWS)
class WindowsShortcutKeysTest {
    private static final List<Wanted> WANTED = List.of(new Wanted("a", KeyCombo.parse("Ctrl+Alt+Shift+Win+F22").orElseThrow(), "test"));
    private static final Duration LONG = Duration.ofMinutes(1);

    private final BlockingQueue<String> told = new LinkedBlockingQueue<>();
    private final WindowsShortcutKeys first = new WindowsShortcutKeys();
    private final WindowsShortcutKeys second = new WindowsShortcutKeys();
    private final Listener listener = new Listener() {
        @Override
        public void pressed(String id) {
            told.add("pressed " + id);
        }

        @Override
        public void released(String id) {
            told.add("released " + id);
        }
    };

    @AfterEach
    void close() {
        first.close();
        second.close();
    }

    @Test
    void tellsOfThePressAndTheReleaseAndGivesTheKeysBack() throws InterruptedException {
        first.apply(WANTED, listener);
        await(first, ShortcutStatus.ACTIVE);
        first.press(1);
        assertEquals("pressed a", next());
        assertEquals("released a", next());

        second.apply(WANTED, listener);
        await(second, ShortcutStatus.TAKEN);
        first.apply(List.of(), listener);
        first.settle();
        second.apply(List.of(), listener);
        second.apply(WANTED, listener);
        await(second, ShortcutStatus.ACTIVE);
    }

    private String next() throws InterruptedException {
        var result = told.poll(LONG.toSeconds(), TimeUnit.SECONDS);
        assertNotNull(result);
        return result;
    }

    private static void await(WindowsShortcutKeys keys, ShortcutStatus status) throws InterruptedException {
        keys.settle();
        assertEquals(status, keys.state("a").status());
    }
}
