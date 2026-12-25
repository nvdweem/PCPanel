package com.getpcpanel.integration.keyboard.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.integration.keyboard.KeystrokeTokens.Wheel;
import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;

/**
 * Functional tests for the Linux keystroke feature's pure string -> X11 keysym mapping (the part of
 * {@link LinuxKeyboard} that runs before any native call). This is the logic that decides whether a
 * configured keystroke can actually be synthesised; a gap here is what made F13-F24 silently
 * unsupported. Resolving the keysym needs no X display, so it is fully unit-testable.
 */
@DisplayName("Linux keystroke key mapping")
class LinuxKeyboardKeystrokeTest {

    @ParameterizedTest
    @CsvSource({
            "ctrl, 0xffe3", "shift, 0xffe1", "alt, 0xffe9",
            "cmd, 0xffeb", "command, 0xffeb", "windows, 0xffeb", "meta, 0xffeb",
    })
    @DisplayName("modifiers map to the expected X11 keysyms")
    void modifiersMap(String token, String expectedHex) {
        assertEquals(Long.decode(expectedHex).longValue(), LinuxKeyboard.modifierKeysym(token));
    }

    @ParameterizedTest
    @CsvSource({ "Ctrl, 0xffe3", "CTRL, 0xffe3", "control, 0xffe3", "Shift, 0xffe1", "Alt, 0xffe9", "Win, 0xffeb" })
    @DisplayName("the key recorder's modifier labels map to the same keysyms")
    void recordedModifiersMap(String token, String expectedHex) {
        assertEquals(Long.decode(expectedHex).longValue(), LinuxKeyboard.modifierKeysym(token));
    }

    @ParameterizedTest
    @CsvSource({ "ArrowLeft, 0xff51", "ArrowDown, 0xff54", "PageUp, 0xff55", "Backspace, 0xff08", "Escape, 0xff1b", "Space, 0x20" })
    @DisplayName("the key recorder's key names map to the expected keysyms")
    void recordedKeysMap(String token, String expectedHex) {
        assertEquals(Long.decode(expectedHex).longValue(), LinuxKeyboard.keysym(token));
    }

    @ParameterizedTest
    @ValueSource(strings = { "wibble", "" })
    @DisplayName("unknown modifier tokens resolve to 0 (the 'bad modifier' sentinel)")
    void unknownModifiersAreZero(String token) {
        assertEquals(0L, LinuxKeyboard.modifierKeysym(token));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 12, 13, 24 })
    @DisplayName("function keys F1-F24 all resolve (regression guard for the F13-F24 gap)")
    void functionKeysResolve(int n) {
        long sym = LinuxKeyboard.keysym("F" + n);
        assertNotEquals(0L, sym, "F" + n + " should map to a keysym");
        // XK_F1..XK_F24 are contiguous from 0xffbe.
        assertEquals(0xffbeL + (n - 1), sym);
    }

    @Test
    @DisplayName("F24 maps to XK_F24 (0xffd5) — the key the native-config generator presses")
    void f24IsTheGeneratorKey() {
        assertEquals(0xffd5L, LinuxKeyboard.keysym("F24"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "A", "a", "Z", "m" })
    @DisplayName("letters map to their lowercase Latin-1 codepoint and are case-insensitive")
    void lettersMap(String token) {
        long sym = LinuxKeyboard.keysym(token);
        assertEquals(Character.toLowerCase(token.charAt(0)), sym);
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "5", "9" })
    @DisplayName("digits map to their ASCII codepoint")
    void digitsMap(String token) {
        assertEquals(token.charAt(0), LinuxKeyboard.keysym(token));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ENTER", "TAB", "SPACE", "BACK_SPACE", "ESCAPE", "ESC", "DELETE", "INSERT",
            "HOME", "END", "PAGE_UP", "PAGE_DOWN", "LEFT", "UP", "RIGHT", "DOWN", "PAUSE",
            "MINUS", "EQUALS", "OPEN_BRACKET", "CLOSE_BRACKET", "BACK_SLASH", "SEMICOLON",
            "QUOTE", "COMMA", "PERIOD", "SLASH", "BACK_QUOTE",
    })
    @DisplayName("every documented navigation/punctuation token resolves to a non-zero keysym")
    void namedKeysResolve(String token) {
        assertTrue(LinuxKeyboard.keysym(token) != 0L, token + " should be a supported key");
    }

    @Test
    @DisplayName("named-key lookup is case-insensitive (UI may send mixed case)")
    void namedKeysAreCaseInsensitive() {
        assertEquals(LinuxKeyboard.keysym("ENTER"), LinuxKeyboard.keysym("enter"));
        assertEquals(LinuxKeyboard.keysym("PAGE_UP"), LinuxKeyboard.keysym("page_up"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "UNDEFINED", "NOPE", "F25", "F0", "??" })
    @DisplayName("unrecognized keys resolve to 0 so executeKeyStroke skips them instead of injecting garbage")
    void unknownKeysAreZero(String token) {
        assertEquals(0L, LinuxKeyboard.keysym(token));
    }

    @ParameterizedTest
    @CsvSource({
            "mute, 0x1008FF12", "next, 0x1008FF17", "prev, 0x1008FF16",
            "stop, 0x1008FF15", "playPause, 0x1008FF14",
    })
    @DisplayName("media buttons map to their XF86Audio* keysyms (Linux global-media regression guard)")
    void mediaKeysMap(VolumeButton button, String expectedHex) {
        assertEquals(Long.decode(expectedHex).longValue(), LinuxKeyboard.mediaKeysym(button));
    }

    @ParameterizedTest
    @EnumSource(VolumeButton.class)
    @DisplayName("every media button resolves to a non-zero keysym so none silently no-ops")
    void everyMediaButtonResolves(VolumeButton button) {
        assertNotEquals(0L, LinuxKeyboard.mediaKeysym(button), button + " should map to a keysym");
    }

    @ParameterizedTest
    @CsvSource({ "UP, 4", "DOWN, 5", "LEFT, 6", "RIGHT, 7" })
    @DisplayName("each wheel direction is the X button that scrolls that way")
    void wheelButtons(Wheel wheel, int expected) {
        assertEquals(expected, LinuxKeyboard.wheelButton(wheel));
    }

    @ParameterizedTest
    @CsvSource({
            "playPause, true, true, true", "next, true, true, true", "prev, true, true, true", "stop, true, true, true",
            "mute, true, true, false",
            "playPause, true, false, false", "playPause, false, true, false", "playPause, false, false, false",
    })
    @DisplayName("media keys go over MPRIS in the Flatpak on Wayland, except mute")
    void mediaKeysOverMpris(VolumeButton button, boolean flatpak, boolean wayland, boolean mpris) {
        assertEquals(mpris, LinuxKeyboard.usesMpris(button, flatpak, wayland));
    }
}
