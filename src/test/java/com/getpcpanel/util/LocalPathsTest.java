package com.getpcpanel.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LocalPathsTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "\\\\host\\share\\x.png", "//host/share/x.png", "/\\host\\share", "\\/host/share", "  \\\\host\\share",
            "\\\\?\\UNC\\host\\share", "\\??\\UNC\\host\\share", "\\\\.\\pipe\\x" })
    void networkAndDevicePathsAreRemote(String path) {
        assertTrue(LocalPaths.isRemote(path));
    }

    @ParameterizedTest
    @ValueSource(strings = { "C:\\icons\\x.png", "/home/me/x.png", "x.png", "Spotify" })
    void otherPathsAreNot(String path) {
        assertFalse(LocalPaths.isRemote(path));
    }

    @ParameterizedTest
    @ValueSource(strings = { "C:\\Program Files (x86)\\VB\\Voicemeeter", "d:/vm" })
    void drivePathsAreLocalWindowsPaths(String path) {
        assertTrue(LocalPaths.isLocalWindowsPath(path));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\\\\host\\share", "//host/share", "Voicemeeter", "..\\vm", "\\vm", "C:vm", "/opt/vm", "" })
    void otherPathsAreNotLocalWindowsPaths(String path) {
        assertFalse(LocalPaths.isLocalWindowsPath(path));
    }
}
