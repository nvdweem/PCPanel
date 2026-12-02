package com.getpcpanel.integration.volume.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.Test;

class AudioAppTest {
    private static AudioSession session(int pid, String exe, String title, boolean playing) {
        return new AudioSession(null, pid, new File(exe), title, null, 1, false) {
            @Override
            public boolean playing() {
                return playing;
            }
        };
    }

    @Test
    void oneEntryPerAppPlayingFirstWithoutSystemSounds() {
        var apps = AudioApp.fromSessions(List.of(
                session(10, "C:/x/zoom.exe", "Zoom", false),
                session(11, "C:/x/chrome.exe", "Chrome", false),
                session(12, "C:/x/chrome.exe", "Chrome", true),
                session(0, "C:/x/svchost.exe", "", true)));
        assertEquals(List.of(new AudioApp("chrome.exe", "Chrome", true), new AudioApp("zoom.exe", "Zoom", false)), apps);
    }
}
