package com.getpcpanel.integration.program;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.getpcpanel.integration.program.IPlatformCommand.WindowsPlatformCommand;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.template.TemplateSegment;
import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.inject.Vetoed;

/** Runs command lines with hostile template values in the real cmd.exe, the way a button does. */
@EnabledOnOs(OS.WINDOWS)
class WindowsCommandLineTest {
    /** Creates the file {@code ran} in the folder the command runs in, when any of it is taken for a command. */
    private static final String PAYLOAD = "type nul>ran";
    /** Every way a batch file commonly reads its arguments. */
    private static final String BATCH = """
            @echo off
            echo(%1
            echo("%~1"
            echo(%~1
            echo(%*
            set "x=%~1"
            echo(%x%
            if "%~1"=="nothing" (echo(%~1)
            call echo(%~1
            setlocal enabledelayedexpansion
            echo(%~1
            echo(%~1 | more
            """;

    @TempDir Path dir;

    static Stream<String> hostile() {
        return Stream.of("\"&" + PAYLOAD, "\"&" + PAYLOAD + "&rem x", "&" + PAYLOAD, "\"\"&" + PAYLOAD, "\\\"&" + PAYLOAD, "^\"&" + PAYLOAD,
                "\"|" + PAYLOAD, "x)&" + PAYLOAD + "&(", "\n" + PAYLOAD, "\r\n" + PAYLOAD + "\r\n", "a\"b\"&" + PAYLOAD + "&\"",
                "%CMDCMDLINE:~-1%&" + PAYLOAD, "%~1&" + PAYLOAD, "!CMDCMDLINE:~-1!&" + PAYLOAD, "^&" + PAYLOAD, "^^^&" + PAYLOAD);
    }

    @ParameterizedTest
    @MethodSource("hostile")
    void aValueNeverRunsAsACommand(String value) throws IOException {
        Files.writeString(dir.resolve("args.bat"), BATCH);
        Files.writeString(dir.resolve("args2.cmd"), BATCH);
        var folder = dir.toString();
        for (var line : List.of(folder + "\\args.bat {{v}}", "\"" + folder + "\\args.bat\" {{v}}", folder + "\\args.bat \"{{v}}\"",
                folder + "\\args.bat --name={{v}} x", folder + "\\args {{v}}", folder + "\\ARGS2 {{v}}", "call " + folder + "\\args {{v}}",
                "start /b /wait \"\" " + folder + "\\args.bat {{v}}", "cd /d " + folder + " && .\\args {{v}}", "echo x && " + folder + "\\args {{v}}",
                "cmd /c echo {{v}}", "echo {{v}} | more", "echo x | echo {{v}}", "start /b /wait echo {{v}}", "call echo {{v}}",
                "call findstr zz {{v}}", "echo {{v}}", "findstr zz {{v}}")) {
            run(line, value);
            assertFalse(Files.exists(dir.resolve("ran")), () -> line + " ran the value " + value);
        }
    }

    @Test
    void aBatchFileReceivesTheTextInOneArgument() throws IOException {
        Files.writeString(dir.resolve("args.bat"), "@echo off\necho(%~1\necho(%~2\n");
        assertEquals(List.of("John Smith, live", "x"), run(dir + "\\args.bat {{v}} x", "John Smith, live"));
        assertEquals(List.of("a,b;c=d", "x"), run(dir + "\\args.bat {{v}} x", "a,b;c=d"));
        assertEquals(List.of("Tom Jerry 100", "x"), run(dir + "\\args {{v}} x", "Tom & Jerry (100%)"));
    }

    @Test
    void anotherProgramReceivesTheTextAsWritten() throws IOException {
        assertEquals(List.of("\"Tom & Jerry (100%)\""), run("echo {{v}}", "Tom & Jerry (100%)").stream().map(l -> l.replace("^", "").replace("\"%", "%").replace("%\"", "%")).toList());
    }

    private List<String> run(String template, String value) throws IOException {
        var at = template.indexOf("{{v}}");
        var segments = Stream.of(TemplateSegment.literal(template.substring(0, at)), TemplateSegment.value(value), TemplateSegment.literal(template.substring(at + 5)))
                             .filter(s -> !s.text().isEmpty()).toList();
        var processes = new Waiting(dir);
        new WindowsPlatformCommand(mock(ISndCtrl.class), processes).exec(segments);
        return processes.output;
    }

    /** Runs what would be launched in the test's folder, and waits for it. */
    @Vetoed
    private static final class Waiting extends ProcessHelper {
        private final Path dir;
        private List<String> output = List.of();

        Waiting(Path dir) {
            this.dir = dir;
        }

        @Override
        public void launch(String... command) throws IOException {
            try {
                var result = run(Duration.ofMinutes(2), command);
                assertTrue(!result.timedOut(), "cmd.exe did not finish");
                output = result.stdout();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }

        @Override
        protected ProcessBuilder builder(String... command) {
            return super.builder(command).directory(dir.toFile());
        }
    }
}
