package com.getpcpanel.integration.keyboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;
import com.getpcpanel.integration.keyboard.KeystrokeTokens.Wheel;

/** Functional tests for the keystroke token vocabulary shared by the three platform backends. */
@Isolated("changes the default locale")
@DisplayName("Keystroke token canonicalization")
class KeystrokeTokensTest {

    @Nested
    @DisplayName("splitting a combo")
    class Splitting {
        @Test
        @DisplayName("yields one token per part, whitespace trimmed")
        void splitsOnPlus() {
            assertEquals(List.of("Ctrl", "Shift", "A"), KeystrokeTokens.split("Ctrl+Shift+A"));
            assertEquals(List.of("ctrl", "a"), KeystrokeTokens.split("ctrl + a"));
        }

        @Test
        @DisplayName("reads a whitespace-only token as the space bar")
        void blankTokenIsSpace() {
            assertEquals(List.of("Ctrl", "SPACE"), KeystrokeTokens.split("Ctrl+ "));
        }

        @Test
        @DisplayName("skips stray separators")
        void skipsEmptyTokens() {
            assertEquals(List.of("ctrl", "a"), KeystrokeTokens.split("ctrl++a"));
            assertEquals(List.of(), KeystrokeTokens.split(""));
        }
    }

    @Nested
    @DisplayName("modifiers")
    class Modifiers {
        @ParameterizedTest
        @CsvSource({
                "ctrl, CTRL", "control, CTRL", "ctl, CTRL",
                "shift, SHIFT",
                "alt, ALT", "option, ALT", "opt, ALT",
                "cmd, META", "command, META", "windows, META", "win, META", "meta, META", "super, META", "os, META",
        })
        @DisplayName("resolve from every accepted spelling")
        void spellings(String token, Modifier expected) {
            assertEquals(expected, KeystrokeTokens.modifier(token));
        }

        @ParameterizedTest
        @CsvSource({ "Ctrl, CTRL", "CTRL, CTRL", "Shift, SHIFT", "Alt, ALT", "Win, META" })
        @DisplayName("resolve regardless of case, so the recorder's labels are understood")
        void caseInsensitive(String token, Modifier expected) {
            assertEquals(expected, KeystrokeTokens.modifier(token));
        }

        @ParameterizedTest
        @ValueSource(strings = { "wibble", "", "A", "ArrowLeft" })
        @DisplayName("are absent for anything that does not name one")
        void unknownIsNull(String token) {
            assertNull(KeystrokeTokens.modifier(token));
        }
    }

    @Nested
    @DisplayName("keys")
    class Keys {
        @ParameterizedTest
        @CsvSource({
                "ArrowLeft, LEFT", "ArrowRight, RIGHT", "ArrowUp, UP", "ArrowDown, DOWN",
                "PageUp, PAGE_UP", "PageDown, PAGE_DOWN", "Backspace, BACK_SPACE",
                "Escape, ESCAPE", "Enter, ENTER", "Delete, DELETE", "Space, SPACE", "Plus, EQUALS",
        })
        @DisplayName("map the recorder's DOM names onto the AWT names the platform tables use")
        void domNames(String token, String expected) {
            assertEquals(expected, KeystrokeTokens.key(token));
        }

        @ParameterizedTest
        @CsvSource({
                "'-', MINUS", "'=', EQUALS", "'[', OPEN_BRACKET", "']', CLOSE_BRACKET",
                "';', SEMICOLON", "',', COMMA", "'.', PERIOD", "'/', SLASH", "'`', BACK_QUOTE",
        })
        @DisplayName("map punctuation characters to their key name")
        void punctuation(String token, String expected) {
            assertEquals(expected, KeystrokeTokens.key(token));
        }

        @ParameterizedTest
        @CsvSource({ "'<', COMMA", "'?', SLASH", "'_', MINUS", "'+', EQUALS", "'!', 1", "')', 0" })
        @DisplayName("map a shifted character to the key that produces it")
        void shiftedPunctuation(String token, String expected) {
            assertEquals(expected, KeystrokeTokens.key(token));
        }

        @Test
        @DisplayName("uppercase, and pass unknown names through unchanged")
        void passThrough() {
            assertEquals("A", KeystrokeTokens.key("a"));
            assertEquals("PAGE_UP", KeystrokeTokens.key("page_up"));
            assertEquals("F13", KeystrokeTokens.key("F13"));
            assertEquals("NOPE", KeystrokeTokens.key("nope"));
        }

        @Test
        @DisplayName("read a blank token as the space bar")
        void blankIsSpace() {
            assertEquals("SPACE", KeystrokeTokens.key(" "));
        }
    }

    @Nested
    @DisplayName("a combo saved before the recorder existed")
    class LegacySpellings {
        @ParameterizedTest
        @CsvSource({
                "ctrl+A, Ctrl+A",
                "ctrl+shift+M, Ctrl+Shift+M",
                "alt+F4, Alt+F4",
                "windows+D, Win+D",
                "ctrl+PAGE_UP, Ctrl+PageUp",
                "ctrl+BACK_SPACE, Ctrl+Backspace",
                "shift+LEFT, Shift+ArrowLeft",
        })
        @DisplayName("resolves to exactly what the recorder writes for the same combo")
        void legacyMatchesRecorded(String legacy, String recorded) {
            assertEquals(canonical(recorded), canonical(legacy));
        }

        private String canonical(String combo) {
            return KeystrokeTokens.split(combo).stream()
                    .map(t -> {
                        var mod = KeystrokeTokens.modifier(t);
                        return mod != null ? mod.name() : KeystrokeTokens.key(t);
                    })
                    .collect(Collectors.joining("+"));
        }
    }

    @Nested
    @DisplayName("mouse wheel")
    class MouseWheel {
        @ParameterizedTest
        @CsvSource({ "scroll_up, UP", "scroll_down, DOWN", "scroll_left, LEFT", "scroll_right, RIGHT", "SCROLL_LEFT, LEFT", " Scroll_Up , UP" })
        @DisplayName("resolves each scroll token regardless of case")
        void scrollTokens(String token, Wheel expected) {
            assertEquals(Optional.of(expected), KeystrokeTokens.wheel(token));
        }

        @ParameterizedTest
        @ValueSource(strings = { "a", "UP", "scroll", "scroll_upward", "" })
        @DisplayName("is absent for a token that names a key")
        void otherTokensAreNotWheel(String token) {
            assertEquals(Optional.empty(), KeystrokeTokens.wheel(token));
        }

        @Test
        @DisplayName("carries its modifiers, so Ctrl+scroll up zooms")
        void modifiedWheel() {
            var tokens = KeystrokeTokens.split("ctrl+scroll_up");
            assertEquals(2, tokens.size());
            assertEquals(Modifier.CTRL, KeystrokeTokens.modifier(tokens.get(0)));
            assertEquals(Optional.of(Wheel.UP), KeystrokeTokens.wheel(tokens.get(1)));
        }
    }

    @Nested
    @DisplayName("lock")
    class Lock {
        @ParameterizedTest
        @ValueSource(strings = { "lock", "LOCK", " Lock ", "ctrl+lock", "Ctrl+Shift+lock" })
        @DisplayName("is an input whose key is lock, so modifier toggles cannot break it")
        void keyIsLock(String input) {
            assertTrue(KeystrokeTokens.isLock(input));
        }

        @ParameterizedTest
        @ValueSource(strings = { "lock+a", "l", "", "win+l", "unlock" })
        @DisplayName("is not a combo whose key is something else")
        void comboIsNotLock(String input) {
            assertFalse(KeystrokeTokens.isLock(input));
        }
    }

    @Nested
    @DisplayName("under a locale with its own case rules")
    class TurkishLocale {
        private final Locale original = Locale.getDefault();

        @AfterEach
        void restoreLocale() {
            Locale.setDefault(original);
        }

        @Test
        @DisplayName("resolves the same, since case folding is locale-independent")
        void turkishDottedIDoesNotBreakLookup() {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            assertEquals(Modifier.META, KeystrokeTokens.modifier("WINDOWS"));
            assertEquals(Modifier.SHIFT, KeystrokeTokens.modifier("SHIFT"));
            assertEquals(Modifier.CTRL, KeystrokeTokens.modifier("Ctrl"));
            assertEquals("I", KeystrokeTokens.key("i"));
        }
    }
}
