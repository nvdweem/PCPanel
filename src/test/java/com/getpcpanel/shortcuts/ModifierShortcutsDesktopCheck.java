package com.getpcpanel.shortcuts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.getpcpanel.shortcuts.ShortcutKeys.Listener;
import com.getpcpanel.shortcuts.ShortcutKeys.Wanted;

/** Has real keys pressed on a desktop, and checks what shortcuts of only Ctrl, Shift, Alt and Win make of them. */
public final class ModifierShortcutsDesktopCheck {
    public enum Key {
        CTRL, ALT, ALT_GR, WIN, K
    }

    /** @param millis how long to do nothing after it */
    public record Step(Key key, boolean down, int millis) {
    }

    @FunctionalInterface
    public interface Presser {
        void press(List<Step> steps) throws Exception;
    }

    private record Told(String what, long nanos) {
    }

    private final Presser presser;
    private final List<Told> told = new CopyOnWriteArrayList<>();

    private ModifierShortcutsDesktopCheck(Presser presser) {
        this.presser = presser;
    }

    public static void check(ModifierKeys keys, Presser presser) throws Exception {
        new ModifierShortcutsDesktopCheck(presser).run(keys);
    }

    private void run(ModifierKeys keys) throws Exception {
        var listener = new Listener() {
            @Override
            public void pressed(String id) {
                told.add(new Told("+" + id, System.nanoTime()));
            }

            @Override
            public void released(String id) {
                told.add(new Told("-" + id, System.nanoTime()));
            }
        };
        try (var shortcuts = new ModifierShortcuts(keys, listener)) {
            shortcuts.apply(List.of(wanted("two", "Ctrl+Alt"), wanted("three", "Ctrl+Win+Alt")));
            Thread.sleep(500);
            expect("a short press", List.of("+two", "-two"), down(Key.CTRL, 30), down(Key.ALT, 60), up(Key.ALT, 30), up(Key.CTRL, 0));
            expect("a held press", List.of("+two", "-two"), down(Key.CTRL, 30), down(Key.ALT, 900), up(Key.ALT, 30), up(Key.CTRL, 0));
            assertTrue(told.get(1).nanos() - told.get(0).nanos() > 400_000_000, "it was held");
            expect("one key more", List.of("+three", "-three"), down(Key.CTRL, 30), down(Key.WIN, 30), down(Key.ALT, 60), up(Key.ALT, 30), up(Key.WIN, 30), up(Key.CTRL, 0));
            expect("a longer combination", List.of(), down(Key.CTRL, 30), down(Key.ALT, 60), down(Key.K, 60), up(Key.K, 500), up(Key.ALT, 30), up(Key.CTRL, 0));
            expect("a longer combination, all at once", List.of(), down(Key.CTRL, 0), down(Key.ALT, 0), down(Key.K, 600), up(Key.K, 0), up(Key.ALT, 0), up(Key.CTRL, 0));
            expect("a key typed before", List.of("+two", "-two"), down(Key.K, 30), up(Key.K, 30), down(Key.CTRL, 30), down(Key.ALT, 60), up(Key.ALT, 30), up(Key.CTRL, 0));
        }
    }

    private void expect(String when, List<String> expected, Step... steps) throws Exception {
        told.clear();
        presser.press(List.of(steps));
        Thread.sleep(500);
        assertEquals(expected, told.stream().map(Told::what).toList(), when);
    }

    private static Wanted wanted(String id, String keys) {
        return new Wanted(id, KeyCombo.parse(keys).orElseThrow(), id);
    }

    private static Step down(Key key, int millis) {
        return new Step(key, true, millis);
    }

    private static Step up(Key key, int millis) {
        return new Step(key, false, millis);
    }
}
