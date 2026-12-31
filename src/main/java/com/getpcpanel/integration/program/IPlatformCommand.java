package com.getpcpanel.integration.program;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TemplateSegment;
import com.getpcpanel.template.Templates;
import com.getpcpanel.platform.MacBuild;
import com.getpcpanel.platform.WindowsBuild;
import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.platform.process.LinuxProcessHelper;
import com.getpcpanel.platform.process.OsxProcessHelper;
import com.getpcpanel.platform.process.OwnProcess;
import com.getpcpanel.platform.process.RunningApps;
import com.getpcpanel.platform.process.WebApps;
import com.getpcpanel.util.LogSafe;
import com.getpcpanel.util.Util;
import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.os.WindowsTools;
import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.WinUser;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

@Log4j2
public abstract class IPlatformCommand {
    public static final String FOCUS = "FOCUS";
    /**
     * A URL ({@code https://…}, {@code mailto:…}, {@code ms-settings:…}): opened by whatever app handles the scheme. A
     * scheme has at least two characters, so a Windows drive path ({@code C:\…}) is not one.
     */
    private static final Pattern URL = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]+:.*");

    /** Runs a program or a command line the user wrote. */
    public void exec(String shortcut) {
        exec(List.of(TemplateSegment.literal(shortcut)));
    }

    /** Renders a Run command's template and runs it, keeping what its tags produce from acting as shell syntax. */
    public void run(String template, TemplateScope scope) {
        exec(Templates.renderSegments(template, scope));
    }

    /**
     * Runs a program or a command line. The literal segments are the user's text; the others are template output,
     * which only ever becomes (part of) an argument.
     */
    public abstract void exec(List<TemplateSegment> command);

    /** Opens a website, folder or document in the app the desktop has for it. */
    public abstract void open(String target);

    /** Ends the program called {@code process}, or with {@link #FOCUS} the one in front, unless that is PCPanel itself. */
    public abstract void kill(String process);

    /** Whether {@code file} is a program to run rather than a document to open. */
    protected abstract boolean isExecutable(File file);

    /** Opens websites, folders and documents in their default app; runs programs and command lines. */
    public void openOrRun(String target) {
        if (opensWithDefaultApp(target)) {
            open(target);
        } else {
            exec(target);
        }
    }

    private boolean opensWithDefaultApp(String target) {
        if (URL.matcher(target).matches()) {
            return true;
        }
        var file = new File(target);
        return file.isDirectory() || (file.isFile() && !isExecutable(file));
    }

    @ApplicationScoped
    @Unremovable
    @LinuxBuild
    public static class LinuxPlatformCommand extends IPlatformCommand {
        @Inject
        LinuxProcessHelper processHelper;
        @Inject
        ProcessHelper processes;
        @Inject
        WindowFocuser windows;

        private static final String DESKTOP_ENTRY_LAUNCH = "gio launch \"$1\" 2>/dev/null || gtk-launch \"$(basename \"$1\" .desktop)\"";

        /** An installed app's desktop entry is launched as the app, not opened as a text file. */
        @Override
        public void openOrRun(String target) {
            if (isDesktopEntry(target)) {
                try {
                    processes.launch(desktopEntryLaunch(target));
                } catch (IOException e) {
                    log.error("Unable to launch {}", target, e);
                }
            } else {
                super.openOrRun(target);
            }
        }

        static boolean isDesktopEntry(String target) {
            return target.startsWith("/") && StringUtils.endsWithIgnoreCase(target, ".desktop");
        }

        /**
         * The entry lives on the host (the installed-app list is read there), so the host launches it: with
         * {@code gio launch}, else by its id with {@code gtk-launch} for a GLib without that command.
         */
        static String[] desktopEntryLaunch(String desktopFile) {
            return FlatpakHost.command("sh", "-c", DESKTOP_ENTRY_LAUNCH, "sh", desktopFile);
        }

        @Override
        public void exec(List<TemplateSegment> command) {
            var shortcut = CommandLine.text(command);
            try {
                var file = new File(shortcut);
                if (file.isDirectory()) {
                    processes.launch("gio", "open", shortcut);
                } else {
                    processes.launch(CommandLine.argv(command));
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public void open(String target) {
            try {
                // The desktop's handlers live on the host, so the Flatpak asks the host to open it.
                processes.launch(FlatpakHost.command("xdg-open", target));
            } catch (IOException e) {
                log.error("Unable to open {}", LogSafe.program(target), e);
            }
        }

        @Override
        protected boolean isExecutable(File file) {
            return file.canExecute();
        }

        @Override
        public void kill(String process) {
            if (WebApps.isWebApp(process)) {
                windows.close(process); // its process is the whole browser's
                return;
            }
            try {
                // the programs are the host's, so the Flatpak has the host end them
                var pids = (FOCUS.equals(process) ? focusedPid() : RunningApps.pidsOf(process, processHelper.programs()).stream())
                        .filter(pid -> pid > 0).map(String::valueOf).toList();
                if (!pids.isEmpty()) {
                    processes.launch(FlatpakHost.command(StreamEx.of("kill").append(pids).toArray(String.class)));
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        private Stream<Long> focusedPid() {
            return processHelper.getActiveWindow().filter(w -> !isOwnWindow(w)).map(w -> (long) w.pid()).stream();
        }

        /** In the Flatpak the window's pid is one of the host's, which says nothing in here; its app id does. */
        private static boolean isOwnWindow(LinuxProcessHelper.ActiveWindow window) {
            return FlatpakHost.inSandbox() ? System.getenv("FLATPAK_ID").equals(window.flatpakAppId()) : OwnProcess.isPid(window.pid());
        }
    }

    @ApplicationScoped
    @Unremovable
    @MacBuild
    @RequiredArgsConstructor
    public static class OsxPlatformCommand extends IPlatformCommand {
        private final OsxProcessHelper processHelper;
        private final ProcessHelper processes;

        @Override
        public void exec(List<TemplateSegment> command) {
            var shortcut = CommandLine.text(command);
            try {
                var file = new File(shortcut);
                if (file.exists()) {
                    processes.launch("/usr/bin/open", file.getAbsolutePath());
                } else {
                    processes.launch(CommandLine.argv(command));
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public void open(String target) {
            try {
                processes.launch("/usr/bin/open", target);
            } catch (IOException e) {
                log.error("Unable to open {}", LogSafe.program(target), e);
            }
        }

        @Override
        protected boolean isExecutable(File file) {
            return file.canExecute();
        }

        @Override
        public void kill(String process) {
            if (FOCUS.equals(process)) {
                var app = processHelper.getFrontmostApp();
                if (app != null && !OwnProcess.isPid(app.pid())) {
                    try {
                        processes.launch("/bin/kill", String.valueOf(app.pid()));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }
            } else {
                // pkill matches by unanchored regex which over-matches (or fails on names with parentheses),
                // so match the exact executable name that the application picker stored
                var name = new File(process).getName();
                ProcessHandle.allProcesses()
                             .filter(ph -> ph.info().command().map(cmd -> new File(cmd).getName().equals(name)).orElse(false))
                             .forEach(ProcessHandle::destroy);
            }
        }
    }

    @ApplicationScoped
    @Unremovable
    @WindowsBuild
    @RequiredArgsConstructor
    public static class WindowsPlatformCommand extends IPlatformCommand {
        private final ISndCtrl sndCtrl;
        private final ProcessHelper processes;

        // Extensions the OS can start directly via CreateProcess (ProcessBuilder). Everything else the
        // application picker accepts as "executable" (.lnk/.bat/.cmd/.msi/.ps1/.vbs/...) needs the shell
        // to resolve a file association or interpreter, so those keep the cmd.exe path below.
        private static final Set<String> DIRECTLY_LAUNCHABLE = Set.of("exe", "com");

        @Override
        public void exec(List<TemplateSegment> command) {
            var shortcut = CommandLine.text(command);
            var file = new File(shortcut);
            try {
                if (file.isDirectory()) {
                    // Open the folder in Explorer without a shell, so spaces / & / % / ^ in the path are
                    // taken literally (cmd's "start" also mis-reads a quoted path as a window title).
                    processes.launch(directoryArgv(file).toArray(String[]::new));
                } else if (file.isFile() && Util.isFileExecutable(file)) {
                    if (canLaunchDirectly(file)) {
                        // A concrete .exe/.com the user pointed at: CreateProcess it directly. No shell
                        // means the whole path is one argument, so metacharacters pass through verbatim.
                        processes.launch(file.getParentFile(), executableArgv(file).toArray(String[]::new));
                    } else {
                        // .lnk/.bat/.msi/scripts can't be CreateProcess'd: ShellExecute opens them as a double-click
                        // does (a shortcut with its own target, arguments and folder). cmd.exe can't: it does not run
                        // a .lnk ("not recognized as a command").
                        shellExecute(file.getAbsolutePath(), file.getParent());
                    }
                } else {
                    // Free-form input: a bare program name resolved via PATH, a URL / protocol handler, or a
                    // full command line with arguments the user typed. The shell is doing real work here
                    // (PATH lookup, argument parsing, ShellExecute of URLs, the user's pipes and &&), so it
                    // stays; template output in it is encoded so the shell reads it as text (CommandLine).
                    var argv = ProcessHelper.splitCommandLine("cmd.exe /c \"" + CommandLine.cmdLine(command, SecondReading.ofThisProcess()) + "\"");
                    argv[0] = WindowsTools.path("cmd.exe"); // after the split, which would cut a path at its spaces
                    processes.launch(argv);
                }
            } catch (IOException e) {
                log.error("Unable to run {}", LogSafe.program(shortcut), e);
            }
        }

        @Override
        public void open(String target) {
            shellExecute(target, null);
        }

        private static void shellExecute(String target, @Nullable String directory) {
            // ShellExecute values at or below 32 are error codes.
            var result = Shell32.INSTANCE.ShellExecute(null, "open", target, null, directory, WinUser.SW_SHOWNORMAL);
            if (result.longValue() <= 32) {
                log.error("Unable to open {} (ShellExecute error {})", LogSafe.program(target), result.longValue());
            }
        }

        @Override
        protected boolean isExecutable(File file) {
            return Util.isFileExecutable(file);
        }

        @Override
        public void kill(String process) {
            var focused = FOCUS.equals(process) ? sndCtrl.getFocusApplication() : null;
            if (FOCUS.equals(process) && (StringUtils.isBlank(focused) || OwnProcess.isExecutable(focused))) {
                return;
            }
            var toKill = stripFile(focused != null ? focused : StringUtils.appendIfMissingIgnoreCase(process, ".exe"));
            try {
                // taskkill.exe is a real executable — run it directly instead of via cmd.exe.
                processes.launch(WindowsTools.path("taskkill.exe"), "/IM", toKill, "/F");
            } catch (IOException e) {
                log.error("Unable to end '{}'", toKill, e);
            }
        }

        private String stripFile(String file) {
            return new File(file).getName();
        }

        static boolean canLaunchDirectly(File file) {
            return DIRECTLY_LAUNCHABLE.contains(StringUtils.lowerCase(FilenameUtils.getExtension(file.getName())));
        }

        static List<String> directoryArgv(File dir) {
            return List.of(WindowsTools.path("explorer.exe"), dir.getAbsolutePath());
        }

        static List<String> executableArgv(File exe) {
            return List.of(exe.getAbsolutePath());
        }
    }
}
