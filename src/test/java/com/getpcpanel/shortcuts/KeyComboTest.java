package com.getpcpanel.shortcuts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;

class KeyComboTest {
    @Test
    void readsWhatTheRecorderWrites() {
        assertEquals(new KeyCombo(Set.of(Modifier.CTRL, Modifier.ALT), "K"), KeyCombo.parse("Ctrl+Alt+K").orElseThrow());
        assertEquals(new KeyCombo(Set.of(Modifier.META), "LEFT"), KeyCombo.parse("Win+ArrowLeft").orElseThrow());
        assertEquals(new KeyCombo(Set.of(Modifier.CTRL), "SLASH"), KeyCombo.parse("Ctrl+/").orElseThrow());
    }

    @Test
    void aFunctionKeyNeedsNoModifier() {
        assertEquals(new KeyCombo(Set.of(), "F13"), KeyCombo.parse("F13").orElseThrow());
        assertEquals(new KeyCombo(Set.of(Modifier.SHIFT), "F1"), KeyCombo.parse("Shift+F1").orElseThrow());
    }

    @Test
    void takesModifiersAlone() {
        var combo = KeyCombo.parse("Ctrl+Win+Alt").orElseThrow();
        assertEquals(new KeyCombo(Set.of(Modifier.CTRL, Modifier.META, Modifier.ALT), ""), combo);
        assertTrue(combo.onlyModifiers());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "K", "Shift+K", "Ctrl", "Ctrl+Ctrl", "Enter", "lock", "Ctrl+scroll_up", "Ctrl+A+B" })
    void refusesWhatCannotBeAShortcut(String keys) {
        assertTrue(KeyCombo.parse(keys).isEmpty());
    }
}
