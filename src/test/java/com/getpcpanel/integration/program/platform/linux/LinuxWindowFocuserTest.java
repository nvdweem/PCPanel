package com.getpcpanel.integration.program.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.util.os.CannedProcessHelper;
import com.getpcpanel.integration.program.WindowFocuser.Result;
import com.getpcpanel.platform.process.LinuxProcessHelper.WindowTool;
import com.getpcpanel.platform.process.LinuxProcessHelper.WindowTool.Kind;

class LinuxWindowFocuserTest {
    private static final WindowTool XDOTOOL = new WindowTool(Kind.XDOTOOL, "xdotool");
    private static final WindowTool KDOTOOL = new WindowTool(Kind.KDOTOOL, "/opt/pcpanel/kdotool");
    private static final WindowTool HYPRCTL = new WindowTool(Kind.HYPRCTL, "hyprctl");

    private List<String> issued;
    /** Canned answers by command line; anything else exits 1 without output, as a tool that found nothing does. */
    private Map<String, String> answers;
    private LinuxWindowFocuser sut;

    @BeforeEach
    void setUp() {
        issued = Collections.synchronizedList(new ArrayList<>());
        answers = new HashMap<>();
        sut = new LinuxWindowFocuser();
        sut.processes = new CannedProcessHelper() {
            @Override
            protected String answer(String line) {
                issued.add(line);
                return answers.get(line);
            }
        };
    }

    @Test
    void xdotoolActivatesTheFirstWindowOfTheApp() {
        answer("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "62914561\n62914562\n");
        answer("xdotool windowactivate 62914561", "");

        assertEquals(Result.FOCUSED, sut.focusOrMinimize(XDOTOOL, "Spotify.exe", false));
        assertEquals(List.of("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "xdotool windowactivate 62914561"), issued);
    }

    @Test
    void anEmptySearchMeansTheAppIsNotRunning() {
        assertEquals(Result.NOT_RUNNING, sut.focusOrMinimize(XDOTOOL, "spotify", false));
        assertEquals(List.of("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "xdotool search --class [sS][pP][oO][tT][iI][fF][yY]"), issued);
    }

    @Test
    void aClassThatOnlyContainsTheNameCountsWhenNoneIsExact() {
        answer("xdotool search --class [cC][hH][rR][oO][mM][eE]", "7\n");
        answer("xdotool windowactivate 7", "");

        assertEquals(Result.FOCUSED, sut.focusOrMinimize(XDOTOOL, "chrome", false));
        assertEquals(List.of("xdotool search --class ^[cC][hH][rR][oO][mM][eE]$", "xdotool search --class [cC][hH][rR][oO][mM][eE]",
                "xdotool windowactivate 7"), issued);
    }

    @Test
    void aWindowThatWontActivateIsSkipped() {
        answer("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "1\n2\n");
        answer("xdotool windowactivate 2", "");

        assertEquals(Result.FOCUSED, sut.focusOrMinimize(XDOTOOL, "spotify", false));
        assertEquals(List.of("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "xdotool windowactivate 1", "xdotool windowactivate 2"), issued);
    }

    @Test
    void theAppInFrontIsMinimisedWhenAsked() {
        answer("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "1\n2\n");
        answer("xdotool getactivewindow", "2\n");
        answer("xdotool windowminimize 2", "");

        assertEquals(Result.MINIMIZED, sut.focusOrMinimize(XDOTOOL, "spotify", true));
        assertEquals(List.of("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "xdotool getactivewindow", "xdotool windowminimize 2"), issued);
    }

    @Test
    void anAppBehindAnotherIsBroughtToTheFrontEvenWhenMinimisingIsOn() {
        answer("xdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "1\n");
        answer("xdotool getactivewindow", "9\n");
        answer("xdotool windowactivate 1", "");

        assertEquals(Result.FOCUSED, sut.focusOrMinimize(XDOTOOL, "spotify", true));
    }

    @Test
    void kdotoolIsDrivenTheSameWay() {
        answer("/opt/pcpanel/kdotool search --class ^[sS][pP][oO][tT][iI][fF][yY]$", "{a1}\n");
        answer("/opt/pcpanel/kdotool windowactivate {a1}", "");

        assertEquals(Result.FOCUSED, sut.focusOrMinimize(KDOTOOL, "spotify", false));
    }

    @Test
    void regexCharactersInTheNameAreMatchedLiterally() {
        sut.focusOrMinimize(XDOTOOL, "/usr/bin/my.app+", false);

        assertEquals(List.of("xdotool search --class ^[mM][yY]\\.[aA][pP][pP]\\+$", "xdotool search --class [mM][yY]\\.[aA][pP][pP]\\+"), issued);
    }

    @Test
    void nothingThatCouldLeaveAScriptStringReachesTheTool() {
        sut.focusOrMinimize(KDOTOOL, "ab\"c`d$e\r\nf", false);

        assertEquals(List.of("/opt/pcpanel/kdotool search --class ^[aA][bB][cC][dD][eE][fF]$",
                "/opt/pcpanel/kdotool search --class [aA][bB][cC][dD][eE][fF]"), issued);
    }

    @Test
    void aNameOfNothingButThoseCharactersMatchesNoWindow() {
        assertEquals(Result.NOT_RUNNING, sut.focusOrMinimize(KDOTOOL, "\"`$.exe", false));
        assertEquals(List.of(), issued);
    }

    @Test
    void hyprlandFocusesByClass() {
        answer("hyprctl dispatch focuswindow class:(?i)^spotify$", "ok\n");

        assertEquals(Result.FOCUSED, sut.focusOrMinimize(HYPRCTL, "spotify", false));
    }

    @Test
    void hyprlandFallsBackToAClassContainingTheName() {
        answer("hyprctl dispatch focuswindow class:(?i)chrome", "ok\n");

        assertEquals(Result.FOCUSED, sut.focusOrMinimize(HYPRCTL, "chrome", false));
        assertEquals(List.of("hyprctl dispatch focuswindow class:(?i)^chrome$", "hyprctl dispatch focuswindow class:(?i)chrome"), issued);
    }

    @Test
    void hyprlandWithoutAMatchingWindowIsNotRunning() {
        answer("hyprctl dispatch focuswindow class:(?i)^spotify$", "No such window found\n");

        assertEquals(Result.NOT_RUNNING, sut.focusOrMinimize(HYPRCTL, "spotify", false));
    }

    private void answer(String commandLine, String output) {
        answers.put(commandLine, output);
    }

    @Test
    void closesEveryWindowOfExactlyThatClass() {
        answer("/opt/pcpanel/kdotool search --class ^[aA]-1$", "{a}\n{b}\n");
        sut.close(KDOTOOL, "a-1");
        assertEquals(List.of("/opt/pcpanel/kdotool search --class ^[aA]-1$", "/opt/pcpanel/kdotool windowclose {a}", "/opt/pcpanel/kdotool windowclose {b}"), issued);
    }

    @Test
    void xdotoolAsksTheWindowToCloseRatherThanDestroyingIt() {
        answer("xdotool search --class ^[aA]-1$", "5\n");
        sut.close(XDOTOOL, "a-1");
        assertEquals(List.of("xdotool search --class ^[aA]-1$", "xdotool windowquit 5"), issued);
    }

    @Test
    void noOtherWindowIsClosedWhenNoneHasTheClass() {
        sut.close(KDOTOOL, "a-1");
        assertEquals(1, issued.size());
    }
}
