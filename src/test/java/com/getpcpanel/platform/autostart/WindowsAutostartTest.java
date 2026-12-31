package com.getpcpanel.platform.autostart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.getpcpanel.rest.model.dto.AutostartStateDto;
import com.getpcpanel.util.os.ProcessHelper;

class WindowsAutostartTest {
    private static final List<String> PROGRAM_FILES = List.of("C:\\Program Files");
    private static final String EXE = "C:\\Users\\Jane Doe\\AppData\\Local\\Programs\\PCPanel\\PCPanel.exe";

    /** As schtasks.exe writes a task: made by any program, with a run level in its data. */
    private static final String ORDINARY_TASK = """
            <?xml version="1.0" encoding="UTF-16"?>
            <Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
              <Principals>
                <Principal id="Author">
                  <LogonType>InteractiveToken</LogonType>
                </Principal>
              </Principals>
              <Data><![CDATA[<Principals><RunLevel>HighestAvailable</RunLevel></Principals>]]></Data>
            </Task>""";
    private static final String ADMINISTRATOR_TASK = ORDINARY_TASK.replace("</LogonType>", "</LogonType>\n      <RunLevel>HighestAvailable</RunLevel>");

    /** Records every command and answers each by its executable: exit code, or 1 when unlisted. */
    private static class FakeRunner implements WindowsAutostart.CommandRunner {
        final List<List<String>> commands = new ArrayList<>();
        /** Whether the Run value "exists" as far as {@code reg query} is concerned; flips on add/delete. */
        boolean runValue;
        boolean task;
        String taskXml = ADMINISTRATOR_TASK;
        /** The user confirms the UAC prompt. */
        boolean confirms = true;

        FakeRunner(boolean runValue, boolean task) {
            this.runValue = runValue;
            this.task = task;
        }

        @Override
        public ProcessHelper.Result run(List<String> command, Duration timeout) {
            var code = exitCode(command);
            return new ProcessHelper.Result(false, code, code == 0 && name(command).equals("schtasks.exe") ? taskXml.lines().toList() : List.of(), List.of());
        }

        private int exitCode(List<String> command) {
            var exe = name(command);
            var named = new ArrayList<>(command);
            named.set(0, exe);
            commands.add(named);
            return switch (exe) {
                case "reg.exe" -> switch (command.get(1)) {
                    case "query" -> runValue ? 0 : 1;
                    case "delete" -> { runValue = false; yield 0; }
                    default -> 2;
                };
                case "schtasks.exe" -> task ? 0 : 1;
                case "powershell.exe" -> {
                    if (!script(command).equals(WindowsAutostart.DELETE_TASK_SCRIPT)) {
                        runValue = true;
                        yield 0;
                    }
                    task &= !confirms;
                    yield confirms ? 0 : 1;
                }
                default -> 2;
            };
        }

        /** The program's name: on Windows it is started by its full path. */
        static String name(List<String> command) {
            return command.getFirst().substring(command.getFirst().lastIndexOf('\\') + 1);
        }

        static String script(List<String> command) {
            return new String(Base64.getDecoder().decode(command.getLast()), StandardCharsets.UTF_16LE);
        }

        List<String> only(String exe) {
            var hits = commands.stream().filter(c -> c.getFirst().equals(exe)).toList();
            assertEquals(1, hits.size(), "expected exactly one " + exe + " call, got " + commands);
            return hits.getFirst();
        }

        boolean ran(String exe) {
            return commands.stream().anyMatch(c -> c.getFirst().equals(exe));
        }
    }

    private static WindowsAutostart supported(FakeRunner runner) {
        return new WindowsAutostart(runner, () -> Optional.of(EXE), PROGRAM_FILES, true);
    }

    private static WindowsAutostart allUsers(FakeRunner runner) {
        return new WindowsAutostart(runner, () -> Optional.of("c:\\program files\\PCPanel\\PCPanel.exe"), PROGRAM_FILES, true);
    }

    @Test
    void unsupportedPlatformReportsNothingAndRefusesChanges() {
        var runner = new FakeRunner(true, true);
        var autostart = new WindowsAutostart(runner, () -> Optional.of(EXE), PROGRAM_FILES, false);
        assertEquals(new AutostartStateDto(false, false), autostart.state());
        assertThrows(Autostart.AutostartException.class, () -> autostart.set(true));
        assertTrue(runner.commands.isEmpty(), "must not touch the machine when unsupported");
    }

    @Test
    void stateComesFromTheRunValueAndTheScheduledTask() {
        assertEquals(new AutostartStateDto(true, false), supported(new FakeRunner(false, false)).state());
        assertEquals(new AutostartStateDto(true, true), supported(new FakeRunner(true, false)).state());
        assertEquals(new AutostartStateDto(true, true, true, false), allUsers(new FakeRunner(false, true)).state());
    }

    @Test
    void stateQueriesUseTheInstallersNames() {
        var runner = new FakeRunner(false, false);
        supported(runner).state();
        assertEquals(List.of("reg.exe", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", "PCPanel"), runner.only("reg.exe"));
        assertEquals(List.of("schtasks.exe", "/Query", "/TN", "PCPanel", "/XML"), runner.only("schtasks.exe"));
    }

    @Test
    void enablingWritesTheInstallersRunValueThroughPowerShell() {
        var runner = new FakeRunner(false, false);
        supported(runner).set(true);

        var ps = runner.only("powershell.exe");
        assertEquals(List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand"), ps.subList(0, 6));
        var script = new String(Base64.getDecoder().decode(ps.get(6)), StandardCharsets.UTF_16LE);
        assertEquals("Set-ItemProperty -LiteralPath 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run' -Name 'PCPanel' -Type String"
                + " -Value '\"" + EXE + "\" quiet'", script);
        assertTrue(supported(runner).state().enabled());
    }

    @Test
    void singleQuotesInTheExePathAreEscapedForPowerShell() {
        var runner = new FakeRunner(false, false);
        new WindowsAutostart(runner, () -> Optional.of("C:\\Users\\O'Brien\\PCPanel.exe"), PROGRAM_FILES, true).set(true);
        var script = new String(Base64.getDecoder().decode(runner.only("powershell.exe").get(6)), StandardCharsets.UTF_16LE);
        assertTrue(script.endsWith("-Value '\"C:\\Users\\O''Brien\\PCPanel.exe\" quiet'"), script);
    }

    @Test
    void disablingDeletesTheRunValue() {
        var runner = new FakeRunner(true, false);
        supported(runner).set(false);
        var deletes = runner.commands.stream().filter(c -> c.get(1).equals("delete")).toList();
        assertEquals(List.of(List.of("reg.exe", "delete", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run", "/v", "PCPanel", "/f")), deletes);
        assertFalse(supported(runner).state().enabled());
    }

    @Test
    void disablingWhenAlreadyOffDoesNotDelete() {
        var runner = new FakeRunner(false, false);
        supported(runner).set(false);
        assertFalse(runner.commands.stream().anyMatch(c -> c.get(1).equals("delete")), "nothing to delete: " + runner.commands);
    }

    @Test
    void theElevatedTaskOfAnAllUsersInstallBlocksBothDirections() {
        var runner = new FakeRunner(false, true);
        var autostart = allUsers(runner);
        assertThrows(Autostart.AutostartException.class, () -> autostart.set(true));
        assertThrows(Autostart.AutostartException.class, () -> autostart.set(false));
        assertFalse(runner.ran("powershell.exe"));
        assertFalse(runner.commands.stream().anyMatch(c -> c.get(1).equals("delete")));
    }

    @Test
    void aTaskWithoutHighestPrivilegesSaysNothing() {
        for (var install : List.<Function<FakeRunner, WindowsAutostart>>of(WindowsAutostartTest::supported, WindowsAutostartTest::allUsers)) {
            var runner = new FakeRunner(false, true);
            runner.taskXml = ORDINARY_TASK;
            assertEquals(new AutostartStateDto(true, false), install.apply(runner).state());
            install.apply(runner).set(true);
            assertEquals(new AutostartStateDto(true, true), install.apply(runner).state());
            install.apply(runner).set(false);
            assertEquals(new AutostartStateDto(true, false), install.apply(runner).state());
            assertTrue(runner.task, "another program's task is left alone");
        }
    }

    @Test
    void aTaskThatCannotBeReadCountsAsElevated() {
        var runner = new FakeRunner(false, true);
        runner.taskXml = "";
        assertTrue(allUsers(runner).state().elevatedTask());
    }

    @Test
    void anElevatedTaskOutsideProgramFilesIsUnsafe() {
        assertEquals(new AutostartStateDto(true, true, true, true), supported(new FakeRunner(false, true)).state());
        var lookalike = new WindowsAutostart(new FakeRunner(false, true), () -> Optional.of("C:\\Program Files Mine\\PCPanel.exe"), PROGRAM_FILES, true);
        assertTrue(lookalike.state().elevatedTaskUnsafe());
    }

    @Test
    void enablingReplacesAnUnsafeTaskByTheRunValue() {
        var runner = new FakeRunner(false, true);
        supported(runner).set(true);
        assertEquals(new AutostartStateDto(true, true), supported(runner).state());
    }

    @Test
    void disablingRemovesAnUnsafeTask() {
        var runner = new FakeRunner(false, true);
        supported(runner).set(false);
        assertEquals(new AutostartStateDto(true, false), supported(runner).state());
    }

    @Test
    void aDeclinedConfirmationChangesNothing() {
        var runner = new FakeRunner(false, true);
        runner.confirms = false;
        assertThrows(Autostart.AutostartException.class, () -> supported(runner).set(true));
        assertTrue(runner.task);
        assertFalse(runner.runValue, "PCPanel would start twice");
    }

    @Test
    void aWriteThatDoesNotStickIsReported() {
        var runner = new FakeRunner(false, false) {
            @Override
            public ProcessHelper.Result run(List<String> command, Duration timeout) {
                var result = super.run(command, timeout);
                if (name(command).equals("powershell.exe")) {
                    runValue = false; // the value never appeared
                }
                return result;
            }
        };
        assertThrows(Autostart.AutostartException.class, () -> supported(runner).set(true));
    }

    @Test
    void anUnknownExePathIsReported() {
        var runner = new FakeRunner(false, false);
        var autostart = new WindowsAutostart(runner, Optional::empty, PROGRAM_FILES, true);
        assertThrows(Autostart.AutostartException.class, () -> autostart.set(true));
        assertFalse(runner.ran("powershell.exe"));
    }
}
