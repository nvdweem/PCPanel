package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.ws.rs.BadRequestException;

import org.junit.jupiter.api.Test;

class SettingsVoicemeeterPathTest {
    private static final String STORED = "C:\\VB\\Voicemeeter";

    @Test
    void aNewNetworkOrRelativeFolderIsRefused() {
        assertThrows(BadRequestException.class, () -> SettingsResource.checkVoicemeeterPath("\\\\host\\share", STORED));
        assertThrows(BadRequestException.class, () -> SettingsResource.checkVoicemeeterPath("Voicemeeter", STORED));
    }

    @Test
    void aLocalFolderAnEmptyFieldAndAnUnchangedValueAreSaved() {
        assertDoesNotThrow(() -> SettingsResource.checkVoicemeeterPath("D:\\Voicemeeter", STORED));
        assertDoesNotThrow(() -> SettingsResource.checkVoicemeeterPath("", STORED));
        // the other settings can still be saved beside a value stored before
        assertDoesNotThrow(() -> SettingsResource.checkVoicemeeterPath("Voicemeeter", "Voicemeeter"));
    }
}
