package com.getpcpanel.integration.streamdeck;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class StreamDeckAppTest {
    private static final List<String> PROGRAM_FILES = List.of("C:\\Program Files", "C:\\Program Files (x86)");

    private static Optional<String> folder(String... executables) {
        return StreamDeckApp.installedFolder(Stream.of(executables), PROGRAM_FILES);
    }

    @Test
    void theAppUnderProgramFilesIsAccepted() {
        assertEquals(Optional.of("C:\\Program Files\\Elgato\\StreamDeck"), folder("C:\\Program Files\\Elgato\\StreamDeck\\StreamDeck.exe"));
    }

    @Test
    void aFileOfItsNameElsewhereIsNot() {
        assertEquals(Optional.empty(), folder("C:\\Users\\me\\Downloads\\StreamDeck.exe", "\\\\host\\share\\StreamDeck.exe",
                "C:\\Program Files Evil\\StreamDeck.exe", "C:\\Program Files\\x\\NotStreamDeck.exe"));
    }

    @Test
    void anImpostorDoesNotHideTheInstalledApp() {
        assertEquals(Optional.of("C:\\Program Files\\Elgato\\StreamDeck"),
                folder("C:\\Temp\\StreamDeck.exe", "C:\\Program Files\\Elgato\\StreamDeck\\StreamDeck.exe"));
    }
}
