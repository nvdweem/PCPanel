package com.getpcpanel.integration.volume.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

class ProcessRolesTest {
    private static final String DISCORD = "\"C:\\Users\\me\\AppData\\Local\\Discord\\app-1.0.9\\Discord.exe\"";

    @Test
    void aProcessStartedWithoutATypeIsMain() {
        assertEquals("main", ProcessRoles.classify(DISCORD));
        assertEquals("main", ProcessRoles.classify("C:\\Windows\\notepad.exe C:\\notes\\todo.txt"));
        assertEquals("main", ProcessRoles.classify(null));
    }

    @Test
    void theAudioServiceIsAudio() {
        assertEquals("audio", ProcessRoles.classify(DISCORD + " --type=utility --utility-sub-type=audio.mojom.AudioService --lang=en-US --service-sandbox-type=audio"));
    }

    @Test
    void otherHelpersAreNamedByTheirType() {
        assertEquals("renderer", ProcessRoles.classify(DISCORD + " --type=renderer --user-data-dir=\"C:\\Users\\me\\AppData\\Roaming\\discord\""));
        assertEquals("utility", ProcessRoles.classify(DISCORD + " --type=utility --utility-sub-type=network.mojom.NetworkService"));
        assertEquals("gpu-process", ProcessRoles.classify(DISCORD + " --type=gpu-process"));
        assertEquals("crashpad-handler", ProcessRoles.classify(DISCORD + " \"--type=crashpad-handler\""));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void readsTheCommandLineOfARunningProcess() {
        var own = ProcessCommandLine.of((int) ProcessHandle.current().pid());

        assertNotNull(own);
        assertTrue(own.toLowerCase().contains("java"), own);
        assertEquals("main", ProcessRoles.of((int) ProcessHandle.current().pid()));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aProcessThatIsGoneHasNoCommandLine() {
        assertNull(ProcessCommandLine.of(Integer.MAX_VALUE - 3));
        assertEquals("main", ProcessRoles.of(Integer.MAX_VALUE - 3));
    }
}
