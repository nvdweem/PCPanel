package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.getpcpanel.platform.IProcessHelper.RunningProgram;

class RunningAppsTest {
    @Test
    void namesAreTheProgramsWithoutPathOrExe() {
        assertEquals("spotify", RunningApps.key("Spotify.EXE"));
        assertEquals(Set.of("spotify", "idea", "java", "gnome-terminal-server"), RunningApps.ofPrograms(List.of(
                new RunningProgram(1, "spotify", "/snap/spotify/90/usr/share/spotify/spotify --type=main"),
                new RunningProgram(2, "idea", "/opt/jbr/bin/java -jar x"),
                new RunningProgram(3, "gnome-terminal-", "/usr/libexec/gnome-terminal-server"))));
    }
}
