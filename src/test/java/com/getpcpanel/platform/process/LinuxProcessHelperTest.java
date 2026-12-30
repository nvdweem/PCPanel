package com.getpcpanel.platform.process;

import org.junit.jupiter.api.parallel.Isolated;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.getpcpanel.platform.process.LinuxProcessHelper.ActiveWindow;
import com.getpcpanel.platform.process.LinuxProcessHelper.CommandOutput;
import com.getpcpanel.rest.model.dto.GnomeFocusDto;
import com.getpcpanel.util.os.CannedProcessHelper;
import com.getpcpanel.util.os.FakeProcess;
import com.getpcpanel.util.os.ProcessHelper;

@Isolated
class LinuxProcessHelperTest {

    /** The app id lives under the [Application] section; a top-level name= (in [Instance]) must be ignored. */
    @Test
    void parsesApplicationNameFromFlatpakInfo() {
        var info = List.of(
                "[Instance]",
                "name=org.should.NotPickThis",
                "instance-id=12345",
                "",
                "[Application]",
                "name=org.mozilla.firefox",
                "runtime=runtime/org.freedesktop.Platform/x86_64/24.08");

        assertEquals("org.mozilla.firefox", LinuxProcessHelper.parseFlatpakAppId(info));
    }

    @Test
    void returnsNullWhenNoApplicationSection() {
        assertNull(LinuxProcessHelper.parseFlatpakAppId(List.of("[Instance]", "name=org.example")));
        assertNull(LinuxProcessHelper.parseFlatpakAppId(List.of()));
    }

    /**
     * Proton/Wine games' host process often does not match their PulseAudio stream (wrapper process, separate
     * PID namespace, or comm truncated to 15 chars), so the window class and window name must also be exposed as
     * match identifiers. Steam sets the class to steam_app_<id> but leaves the name as the game title (#96).
     */
    @Test
    void identifiersIncludeWindowClassAndName() {
        var window = new ActiveWindow(4321, null, null, "steam_app_945360", "Among Us");

        assertEquals(Set.of("steam_app_945360", "Among Us"), window.identifiers());
    }

    /** Identifiers are a de-duplicated set of the non-blank names; blanks and nulls are dropped. */
    @Test
    void identifiersDeduplicateAndDropBlanks() {
        var window = new ActiveWindow(1, "firefox", "", "firefox", null);

        assertEquals(Set.of("firefox"), window.identifiers());
        assertEquals("firefox", window.primaryIdentifier(), "process is preferred over the (duplicate) window class");
    }

    /**
     * Pre-2021 xdotool (e.g. 3.20160805 on Linux Mint/Cinnamon) has no {@code getwindowclassname} and aborts the
     * whole chained call on it, printing nothing - so focus volume silently did nothing (#112). The no-class
     * variant must keep the universally supported pid+name and drop only getwindowclassname.
     */
    @Test
    void windowQueryDropsOnlyClassnameWhenUnsupported() {
        assertArrayEquals(new String[] { "getactivewindow", "getwindowpid", "getwindowclassname", "getwindowname" },
                LinuxProcessHelper.windowQuerySubcommands(true));

        var noClass = LinuxProcessHelper.windowQuerySubcommands(false);
        assertArrayEquals(new String[] { "getactivewindow", "getwindowpid", "getwindowname" }, noClass);
        assertFalse(List.of(noClass).contains("getwindowclassname"), "the unsupported subcommand must be dropped");
    }

    /** The window name is the last-resort identifier, used for both matching and display when nothing else is known. */
    @Test
    void windowNameIsTheFallbackIdentifier() {
        var window = new ActiveWindow(1, null, null, null, "Deadlock");

        assertEquals(Set.of("Deadlock"), window.identifiers());
        assertEquals("Deadlock", window.primaryIdentifier());
    }

    /**
     * A tool that ran and said nothing must not look like a tool that was never tried. #151 was reported from a
     * Flatpak, where kdotool is bundled and xdotool is a host-spawn shim, so both always exist — the exit code
     * and stderr are the only things that distinguish "no window is focused" from "this cannot work here", and
     * they used to be discarded.
     */
    @Test
    void failureDetailKeepsWhatTheToolSaid() {
        var failed = new CommandOutput(1, List.of(), "Failed to connect to KWin: ServiceUnknown");

        assertTrue(failed.failureDetail().contains("ServiceUnknown"), "stderr is the whole diagnosis: " + failed.failureDetail());
        assertTrue(failed.failureDetail().contains("exit 1"));
    }

    /** A clean exit with no output is a real outcome too (nothing focused), and must read differently from an error. */
    @Test
    void failureDetailDistinguishesASilentSuccessFromAnError() {
        var quiet = new CommandOutput(0, List.of(), "");

        assertEquals("no window reported", quiet.failureDetail());
    }

    /**
     * On KDE the supported helper is bundled, so a failure is a fault worth quoting. On X11 anywhere else the
     * helper is xdotool, which we do not ship — "install it" is the answer. On a non-KDE Wayland session
     * neither can work: GNOME's Introspect API is allow-listed to the desktop portals and wlroots exposes no
     * equivalent, so the honest answer is that the desktop cannot do this (#151).
     */
    @Test
    void theReasonNamesTheHelperThatCouldHaveWorked() {
        assertTrue(LinuxProcessHelper.focusUnavailableReason("KDE", null, "kdotool: exit 1 - no KWin", "not tried", "not tried")
                                     .contains("no KWin"), "on KDE, quote what kdotool said");

        assertTrue(LinuxProcessHelper.focusUnavailableReason("XFCE", ":0", "not installed", "xdotool: exit 1", "not tried")
                                     .contains("Installing xdotool"), "on X11, xdotool is installable and not bundled");

        assertTrue(LinuxProcessHelper.focusUnavailableReason("Hyprland", null, "not tried", "not tried", "hyprctl: exit 1 - no socket")
                                     .contains("no socket"), "on Hyprland, quote what hyprctl said");

        var wayland = LinuxProcessHelper.focusUnavailableReason("sway", null, "not tried", "not tried", "not tried");
        assertTrue(wayland.contains("sway"), wayland);
        assertTrue(wayland.contains("cannot work here"), "say it is unsupported rather than implying misconfiguration: " + wayland);
    }

    @Test
    void onGnomeTheReasonNamesTheStepThatIsLeft() {
        assertTrue(LinuxProcessHelper.gnomeReason(new GnomeFocusDto(true, false, false, null), "").contains("Switch on Focused app on GNOME"));
        assertTrue(LinuxProcessHelper.gnomeReason(new GnomeFocusDto(true, true, false, null), "").contains("Log out and in again"));
        assertEquals("too old", LinuxProcessHelper.gnomeReason(new GnomeFocusDto(true, false, false, "too old"), ""));
        assertTrue(LinuxProcessHelper.gnomeReason(new GnomeFocusDto(true, true, true, null), "timed out").contains("timed out"));
    }

    /**
     * Hyprland answers over its own IPC socket, so the identifiers arrive as one JSON object rather than the
     * chained xdotool subcommands. pid, class and title are the three the matcher needs (#96).
     */
    @Test
    void parsesTheFocusedWindowFromHyprctlJson() {
        var window = LinuxProcessHelper.readHyprlandWindow("""
                {
                    "address": "0x56528f356cf0",
                    "mapped": true,
                    "workspace": { "id": 3, "name": "3" },
                    "class": "steam_app_945360",
                    "title": "Among Us",
                    "pid": 8122,
                    "xwayland": false
                }""").window();
        assertNotNull(window);

        assertEquals(8122, window.pid());
        assertEquals("steam_app_945360", window.windowClass());
        assertEquals("Among Us", window.title());
    }

    /**
     * With nothing focused hyprctl prints an empty object. That is hyprctl answering, not failing, and it must
     * read differently from output we could not parse: an empty workspace or a focused layer surface (launcher,
     * lock screen) is normal on a working Hyprland setup, and treating it as a failure fired the one-shot
     * "focused-app control unavailable" notification at users whose focus volume works fine.
     */
    @Test
    void noFocusedWindowIsAnAnswerAndNotAFailure() {
        var nothingFocused = LinuxProcessHelper.readHyprlandWindow("{}");
        assertNull(nothingFocused.window());
        assertTrue(nothingFocused.nothingFocused(), "an empty object is hyprctl saying nothing is focused");

        assertNull(LinuxProcessHelper.readHyprlandWindow("{\"address\": \"0x1\"}").window(), "an absent pid is the same answer");
        assertTrue(LinuxProcessHelper.readHyprlandWindow("{\"address\": \"0x1\"}").nothingFocused());

        for (var unreadable : List.of("", "Invalid")) {
            var answer = LinuxProcessHelper.readHyprlandWindow(unreadable);
            assertNull(answer.window(), unreadable);
            assertFalse(answer.nothingFocused(), "unreadable output must not pass as an answer: " + unreadable);
        }
    }

    /** A window can legitimately carry no class or title; the pid alone still resolves it. */
    @Test
    void aWindowWithoutClassOrTitleStillResolves() {
        var window = LinuxProcessHelper.readHyprlandWindow("{\"pid\": 42, \"class\": \"\", \"title\": \"\"}").window();

        assertNotNull(window);
        assertEquals(42, window.pid());
        assertNull(window.windowClass());
        assertNull(window.title());
    }

    /**
     * Focus volume resolves the window on the command thread, so a tool that hangs (kdotool waiting on an
     * unresponsive KWin over D-Bus) must be killed at the deadline instead of stalling every knob.
     */
    @Test
    void aHungToolIsKilledAtTheDeadline() {
        var sut = new LinuxProcessHelper();
        sut.processHelper = new ProcessHelper() {
            @Override
            public ProcessBuilder builder(String... command) {
                return super.builder(FakeProcess.command("hang"));
            }
        };
        var before = ProcessHandle.current().children().filter(ProcessHandle::isAlive).map(ProcessHandle::pid).toList();

        var output = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> sut.run("kdotool", "getactivewindow"));

        assertTrue(output.failureDetail().startsWith("timed out"), output.failureDetail());
        assertTrue(output.stdout().isEmpty(), "a killed tool's partial output must not be used");
        assertEquals(before, ProcessHandle.current().children().filter(ProcessHandle::isAlive).map(ProcessHandle::pid).toList(),
                "the hung tool must be killed, not leaked");
    }

    /** Only a tool that says it doesn't know the subcommand lacks it; any other failure must not cost the window class. */
    @Test
    void onlyAnUnknownCommandMeansTheWindowClassIsUnsupported() {
        assertTrue(new CommandOutput(1, List.of(), "xdotool: Unknown command: getwindowclassname Run 'xdotool help' if you want a command list")
                .lacksWindowClass());
        assertFalse(new CommandOutput(1, List.of(), "Error: No such object path '/Scripting/Script2'").lacksWindowClass());
        assertFalse(new CommandOutput(0, List.of(), "").lacksWindowClass());
    }

    /** xdotool 3.20160805 (Ubuntu, Mint) reads the unknown subcommand as a window number, and fails with an X error on window 0. */
    @Test
    void anXdotoolThatTakesTheClassSubcommandForAWindowIsAskedWithoutIt() {
        var sut = new LinuxProcessHelper();
        sut.kwin = new KwinFocus() {
            @Override
            FocusAnswer ask() {
                return FocusAnswer.none("not on this desktop");
            }
        };
        sut.processHelper = new CannedProcessHelper() {
            @Override
            public Result run(Duration timeout, Map<String, String> env, String... command) {
                return List.of(command).contains("getwindowclassname")
                        ? new Result(false, 1, List.of(), List.of("X Error of failed request:  BadWindow (invalid Window parameter)"))
                        : super.run(timeout, env, command);
            }

            @Override
            protected String answer(String line) {
                return !line.contains("xdotool") ? null : line.contains("getactivewindow") ? "4242\nA song" : "/usr/bin/xdotool";
            }
        };

        var window = sut.getActiveWindow().orElseThrow();

        assertEquals(4242, window.pid());
        assertEquals("A song", window.windowName());
    }

    @Test
    void readsProgramsByColumnAsNamesCanHoldSpaces() {
        assertEquals(java.util.List.of(
                new com.getpcpanel.platform.IProcessHelper.RunningProgram(4399, 1, "firefox", "/snap/firefox/8545/firefox"),
                new com.getpcpanel.platform.IProcessHelper.RunningProgram(6351, 4399, "Privileged Cont", "/snap/firefox/8545/firefox -contentproc")),
                LinuxProcessHelper.parsePrograms(java.util.List.of(
                        "      4399          1 firefox         /snap/firefox/8545/firefox",
                        "      6351       4399 Privileged Cont /snap/firefox/8545/firefox -contentproc",
                        "error: something else went wrong here")));
    }
}
