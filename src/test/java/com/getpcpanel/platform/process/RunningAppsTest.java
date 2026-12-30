package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.getpcpanel.platform.IProcessHelper;
import com.getpcpanel.platform.IProcessHelper.RunningProgram;
import com.getpcpanel.platform.process.DesktopWindows.DesktopWindow;

import jakarta.enterprise.inject.Instance;

class RunningAppsTest {
    @Test
    void namesAreTheProgramsWithoutPathOrExe() {
        assertEquals("spotify", RunningApps.key("Spotify.EXE"));
        assertEquals(Set.of("spotify", "idea", "java", "gnome-terminal-server"), RunningApps.ofPrograms(List.of(
                new RunningProgram(1, 0, "spotify", "/snap/spotify/90/usr/share/spotify/spotify --type=main"),
                new RunningProgram(2, 0, "idea", "/opt/jbr/bin/java -jar x"),
                new RunningProgram(3, 0, "gnome-terminal-", "/usr/libexec/gnome-terminal-server"))));
    }

    @Test
    void anAppsProcessesAreFoundByItsWholeName() {
        var programs = List.of(
                new RunningProgram(1, 0, "code", "/usr/share/code/code --type=renderer"),
                new RunningProgram(2, 0, "codex", "/usr/bin/codex"),
                new RunningProgram(3, 0, "Code", "/opt/Code.exe"));

        assertEquals(List.of(1L, 3L), RunningApps.pidsOf("code", programs));
        assertEquals(List.of(), RunningApps.pidsOf("cod", programs));
    }

    @Test
    void anOpenWebAppCountsAsRunningByItsWindow() {
        var windows = List.of(new DesktopWindow(9, "msedge-eoficlgicibekocmfdomjbfnjmehnhcd-Default", null, false), new DesktopWindow(9, "microsoft-edge", null, false), new DesktopWindow(3, null, null, false));

        assertEquals(List.of("msedge-eoficlgicibekocmfdomjbfnjmehnhcd-Default"), LinuxProcessHelper.webApps(windows));
        assertTrue(WebApps.isWebApp("crx_eoficlgicibekocmfdomjbfnjmehnhcd"));
        assertTrue(WebApps.isWebApp("chrome-outlook.office.com__mail_-Default"));
        for (var other : new String[] { "teams-for-linux_teams-for-linux", "firefox_firefox", "com.slack.Slack", "msedge", "steam_app_570", null }) {
            assertFalse(WebApps.isWebApp(other), other);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aWebAppIsLookedUpAmongTheWindowsOnly() {
        IProcessHelper helper = mock(IProcessHelper.class);
        when(helper.openWebApps()).thenReturn(List.of("msedge-eoficlgicibekocmfdomjbfnjmehnhcd-Default"));
        var sut = new RunningApps();
        sut.processes = mock(Instance.class);
        when(sut.processes.isResolvable()).thenReturn(true);
        when(sut.processes.get()).thenReturn(helper);

        assertTrue(sut.runsNow("msedge-eoficlgicibekocmfdomjbfnjmehnhcd-default"));
        assertFalse(sut.runsNow("crx_eoficlgicibekocmfdomjbfnjmehnhcd"));
        verify(helper, never()).programs();
    }

    @Test
    void anAppIsEndedByItsMainProcessNotByTheOnesThatStarted() {
        var programs = List.of(
                new RunningProgram(10, 1, "teams", "/snap/teams/teams"),
                new RunningProgram(11, 10, "teams", "/snap/teams/teams --type=zygote"),
                new RunningProgram(12, 11, "teams", "/snap/teams/teams --type=gpu-process"),
                new RunningProgram(13, 10, "sh", "/bin/sh helper"),
                new RunningProgram(14, 13, "teams", "/snap/teams/teams --type=renderer"),
                new RunningProgram(20, 1, "teams", "/snap/teams/teams --profile=2"));

        assertEquals(List.of(10L, 20L), RunningApps.pidsOf("teams", programs));
    }
}
