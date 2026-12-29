package com.getpcpanel.util.os;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WindowsToolsTest {
    @Test
    void windowsOwnProgramsAreStartedFromTheWindowsFolder() {
        assertEquals("C:\\Windows\\System32\\reg.exe", WindowsTools.path("C:\\Windows", "reg.exe"));
        assertEquals("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe", WindowsTools.path("C:\\Windows\\", "powershell.exe"));
        assertEquals("C:\\Windows\\explorer.exe", WindowsTools.path("C:\\Windows", "explorer.exe"));
    }

    @Test
    void withoutAWindowsFolderTheNameIsUsed() {
        assertEquals("cmd.exe", WindowsTools.path(null, "cmd.exe"));
        assertEquals("cmd.exe", WindowsTools.path(" ", "cmd.exe"));
    }
}
