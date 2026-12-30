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

    @Test
    void anAppsProcessesAreFoundByItsWholeName() {
        var programs = List.of(
                new RunningProgram(1, "code", "/usr/share/code/code --type=renderer"),
                new RunningProgram(2, "codex", "/usr/bin/codex"),
                new RunningProgram(3, "Code", "/opt/Code.exe"));

        assertEquals(List.of(1L, 3L), RunningApps.pidsOf("code", programs));
        assertEquals(List.of(), RunningApps.pidsOf("cod", programs));
    }
}
