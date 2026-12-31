package com.getpcpanel.shortcuts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.shortcuts.ShortcutKeys.Wanted;

class ModifierShortcutsTest {
    private static final Modifier CTRL = Modifier.CTRL;
    private static final Modifier ALT = Modifier.ALT;
    private static final Modifier WIN = Modifier.META;
    private static final long STEP_MS = 10;

    private List<String> told;
    private Set<Modifier> held;
    private boolean other;
    private long now;
    private ModifierShortcuts shortcuts;

    @BeforeEach
    void create() {
        told = new ArrayList<>();
        held = Set.of();
        other = false;
        now = 0;
        shortcuts = new ModifierShortcuts(new ModifierKeys() {
            @Override
            public Set<Modifier> held() {
                return held == null ? null : held.isEmpty() ? EnumSet.noneOf(Modifier.class) : EnumSet.copyOf(held);
            }

            @Override
            public boolean otherKey() {
                return other;
            }
        }, new ShortcutKeys.Listener() {
            @Override
            public void pressed(String id) {
                told.add("+" + id);
            }

            @Override
            public void released(String id) {
                told.add("-" + id);
            }
        });
        shortcuts.pause(true); // this test looks instead of its thread
        shortcuts.apply(List.of(wanted("two", "Ctrl+Alt"), wanted("three", "Ctrl+Win+Alt")));
        keys(50);
    }

    private static Wanted wanted(String id, String keys) {
        return new Wanted(id, KeyCombo.parse(keys).orElseThrow(), id);
    }

    private void keys(long millis, Modifier... modifiers) {
        held = Set.of(modifiers);
        pass(millis);
    }

    private void pass(long millis) {
        for (var end = now + millis; now < end; now += STEP_MS) {
            shortcuts.step(now);
        }
    }

    @Test
    void aShortPressCountsWhenAllKeysAreUp() {
        keys(30, CTRL);
        keys(100, CTRL, ALT);
        keys(30, ALT);
        assertEquals(List.of(), told);
        keys(30);
        assertEquals(List.of("+two", "-two"), told);
    }

    @Test
    void heldItRunsUntilOneKeyComesUp() {
        keys(200, CTRL, ALT);
        assertEquals(List.of(), told);
        keys(100, CTRL, ALT);
        assertEquals(List.of("+two"), told);
        other = true; // it goes on while something is typed or clicked
        keys(500, CTRL, ALT);
        assertEquals(List.of("+two"), told);
        other = false;
        keys(300, ALT);
        keys(30);
        assertEquals(List.of("+two", "-two"), told);
    }

    @Test
    void onTheWayToAndFromALongerOneOnlyThatOneCounts() {
        keys(200, CTRL, ALT);
        keys(100, CTRL, ALT, WIN);
        keys(400, CTRL, ALT);
        keys(30);
        assertEquals(List.of("+three", "-three"), told);
        told.clear();
        keys(300, CTRL, ALT, WIN);
        keys(400, CTRL, ALT);
        keys(30);
        assertEquals(List.of("+three", "-three"), told);
    }

    @Test
    void anotherKeyMakesItSomethingElseUntilAllAreUp() {
        keys(100, CTRL, ALT);
        other = true;
        pass(STEP_MS);
        other = false;
        keys(400, CTRL, ALT);
        keys(30, CTRL);
        keys(400, CTRL, ALT);
        keys(30);
        assertEquals(List.of(), told);
        keys(50, CTRL, ALT);
        keys(30);
        assertEquals(List.of("+two", "-two"), told);
    }

    @Test
    void lettingGoAndPressingMoreIsNoCombination() {
        keys(50, CTRL, WIN);
        keys(50, CTRL);
        keys(400, CTRL, ALT);
        keys(30);
        assertEquals(List.of(), told);
    }

    @Test
    void keysTheSystemNoLongerTellsAboutAreNoShortPress() {
        keys(100, CTRL, ALT);
        held = null; // as with Ctrl+Alt+Del
        pass(100);
        keys(50);
        assertEquals(List.of(), told);

        keys(300, CTRL, ALT);
        held = null;
        pass(20);
        assertEquals(List.of("+two", "-two"), told);
    }
}
