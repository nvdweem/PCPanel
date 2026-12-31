package com.getpcpanel.platform.autostart;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.Main;
import com.getpcpanel.rest.model.dto.AutostartStateDto;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.os.ProgramFiles;
import com.getpcpanel.util.os.WindowsTools;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The "start with Windows" registration, shared with the installer: the {@code HKCU\...\Run} value named
 * {@code PCPanel} holding {@code "<exe>" quiet} (the {@code quiet} argument is what marks a launch as the
 * OS's, see {@link Main#isAutostartLaunch}), and the elevated scheduled task of the same name that the
 * installer's "run as administrator" option creates instead. The installer seeds its startup choice
 * from these on every upgrade, so a change made here survives updates.
 *
 * <p>The registry and the task are reached through {@code reg.exe}, {@code schtasks.exe} and
 * {@code powershell.exe} rather than JNA, so nothing new has to be registered for the native image. Only
 * the write needs PowerShell: the value data carries quotes, and Windows {@link ProcessBuilder} rejects
 * an argument with embedded quotes, so the script travels base64-encoded in {@code -EncodedCommand}.
 * Reads and the delete take plain arguments.
 *
 * <p>Only a task with highest privileges counts, as in the installer: every program can make one of our name without
 * administrator rights, and it says nothing about how PCPanel starts.
 *
 * <p>The installer creates that task only for an install under Program Files. A task next to an install elsewhere starts
 * a file as administrator that any program of the user can replace, so it is {@linkplain AutostartStateDto#elevatedTaskUnsafe()
 * reported}, and {@link #set} removes it after one UAC confirmation (none when PCPanel itself runs as administrator).
 *
 * <p>Only an installed Windows build is {@linkplain AutostartStateDto#supported() supported}: the value
 * points at the running executable, which is only PCPanel itself in the native image.
 */
@Log4j2
@ApplicationScoped
public class WindowsAutostart implements Autostart {
    static final String RUN_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    static final String RUN_KEY_PS = "HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    /** Value and task name; keep in sync with {@code packaging/windows/pcpanel.iss}. */
    static final String NAME = "PCPanel";
    /** reg.exe and schtasks.exe answer at once; PowerShell can take a few seconds to start on a busy machine. */
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(30);
    /** Long enough for the user to answer the UAC prompt, which Windows itself closes after two minutes. */
    private static final Duration ELEVATED_TIMEOUT = Duration.ofMinutes(3);
    /** Waits for the elevated schtasks.exe; a declined prompt throws. */
    static final String DELETE_TASK_SCRIPT = "try { $p = Start-Process -FilePath ([Environment]::GetFolderPath('System') + '\\schtasks.exe')"
            + " -ArgumentList '/Delete /TN " + NAME + " /F' -Verb RunAs -WindowStyle Hidden -Wait -PassThru; exit $p.ExitCode } catch { exit 1 }";

    /** Runs a command to completion, or throws when it does not get there in time. */
    @FunctionalInterface
    public interface CommandRunner {
        ProcessHelper.Result run(List<String> command, Duration timeout) throws IOException, InterruptedException;
    }

    private final CommandRunner runner;
    private final Supplier<Optional<String>> exePath;
    private final List<String> programFiles;
    private final boolean platformSupported;

    @Inject
    public WindowsAutostart(ProcessHelper processes) {
        this((command, timeout) -> exec(processes, command, timeout), () -> ProcessHandle.current().info().command(),
                ProgramFiles.folders(), SystemUtils.IS_OS_WINDOWS && isNativeImage());
    }

    WindowsAutostart(CommandRunner runner, Supplier<Optional<String>> exePath, List<String> programFiles, boolean platformSupported) {
        this.runner = runner;
        this.exePath = exePath;
        this.programFiles = programFiles;
        this.platformSupported = platformSupported;
    }

    @Override
    public AutostartStateDto state() {
        if (!platformSupported) {
            return new AutostartStateDto(false, false);
        }
        var task = elevatedTaskExists();
        return new AutostartStateDto(true, task || runValueExists(), task, task && !isInProgramFiles());
    }

    /**
     * Registers or removes the {@code HKCU\Run} value, and verifies the registry now says so. An unsafe administrator task is
     * removed first, whichever way the switch goes: on then means a normal start.
     */
    @Override
    public void set(boolean enabled) {
        if (!platformSupported) {
            throw new AutostartException("Start with Windows can only be changed on an installed Windows build.");
        }
        if (elevatedTaskExists()) {
            if (isInProgramFiles()) {
                throw new AutostartException("Windows starts PCPanel through the administrator task the installer set up; run the installer to change that.");
            }
            removeElevatedTask();
        }
        if (enabled) {
            var exe = exePath.get().orElseThrow(() -> new AutostartException("The path of the running PCPanel executable is unknown."));
            var value = "\"" + exe + "\" " + Main.AUTOSTART_ARG;
            var script = "Set-ItemProperty -LiteralPath '" + RUN_KEY_PS + "' -Name '" + NAME + "' -Type String -Value '" + value.replace("'", "''") + "'";
            runPowerShell(script, COMMAND_TIMEOUT);
            log.info("Registered PCPanel to start with Windows: {}", value);
        } else if (runValueExists()) {
            run(List.of(WindowsTools.path("reg.exe"), "delete", RUN_KEY, "/v", NAME, "/f"), COMMAND_TIMEOUT);
            log.info("Removed the start-with-Windows registration");
        }
        if (runValueExists() != enabled) {
            throw new AutostartException("The start-with-Windows registration could not be " + (enabled ? "written." : "removed."));
        }
    }

    private void removeElevatedTask() {
        runPowerShell(DELETE_TASK_SCRIPT, ELEVATED_TIMEOUT);
        if (elevatedTaskExists()) {
            throw new AutostartException("The administrator startup was not removed. Windows asks you to confirm it.");
        }
        log.info("Removed the administrator startup task, which started PCPanel from outside Program Files");
    }

    /** Whether only administrators can replace the running executable. */
    private boolean isInProgramFiles() {
        return ProgramFiles.contains(programFiles, exePath.get().orElse(""));
    }

    private boolean runValueExists() {
        return exitCode(List.of(WindowsTools.path("reg.exe"), "query", RUN_KEY, "/v", NAME)) == 0;
    }

    private boolean elevatedTaskExists() {
        var task = run(List.of(WindowsTools.path("schtasks.exe"), "/Query", "/TN", NAME, "/XML"), COMMAND_TIMEOUT);
        return task.exitCode() == 0 && runsElevated(String.join("\n", task.stdout()));
    }

    /**
     * Whether a task runs with highest privileges, by its XML, which reads the same in every language of Windows. A task that
     * can't be read counts as one that does. Only the principals are looked at: the task's data, further down, holds
     * any text its maker likes, unescaped.
     */
    static boolean runsElevated(String xml) {
        var principals = StringUtils.substringBetween(xml, "<Principals>", "</Principals>");
        return principals == null || principals.contains("<RunLevel>HighestAvailable</RunLevel>");
    }

    private void runPowerShell(String script, Duration timeout) {
        var encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        run(List.of(WindowsTools.path("powershell.exe"), "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded), timeout);
    }

    private int exitCode(List<String> command) {
        return run(command, COMMAND_TIMEOUT).exitCode();
    }

    private ProcessHelper.Result run(List<String> command, Duration timeout) {
        try {
            return runner.run(command, timeout);
        } catch (IOException e) {
            throw new AutostartException("Could not run " + command.getFirst() + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AutostartException("Interrupted while running " + command.getFirst());
        }
    }

    private static ProcessHelper.Result exec(ProcessHelper processes, List<String> command, Duration timeout) throws IOException, InterruptedException {
        var result = processes.run(timeout, command.toArray(String[]::new));
        if (result.timedOut()) {
            throw new IOException("it did not finish within " + timeout.toSeconds() + "s");
        }
        return result;
    }

    @SuppressWarnings("AccessOfSystemProperties")
    private static boolean isNativeImage() {
        return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
    }
}
