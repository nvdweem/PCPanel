package com.getpcpanel.alerts.platform.linux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.platform.process.DesktopWindows.DesktopWindow;
import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The program file names of the desktop's windows. The desktop gives the host's process ids, which mean nothing inside
 * the Flatpak, so there the host is asked, once per process.
 */
@Log4j2
@LinuxBuild
@ApplicationScoped
class LinuxPrograms {
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final String ON_HOST = "readlink \"/proc/$1/exe\" || cat \"/proc/$1/comm\"";

    @Inject ProcessHelper processes;

    private final Map<Integer, String> known = new ConcurrentHashMap<>();

    /** Forgets the processes that have no window any more, as their ids come back for others. */
    void keepOnly(List<DesktopWindow> windows) {
        known.keySet().retainAll(windows.stream().map(DesktopWindow::pid).collect(Collectors.toSet()));
    }

    /** The program of a window, else its window class; empty when it has neither. */
    String of(DesktopWindow window) {
        var program = known.computeIfAbsent(window.pid(), this::read);
        return program.isEmpty() ? StringUtils.defaultString(window.windowClass()) : program;
    }

    private String read(int pid) {
        if (!FlatpakHost.inSandbox()) {
            return StringUtils.defaultString(LinuxXcb.program(pid));
        }
        try {
            var lines = processes.run(TIMEOUT, ProcessHelper.PARSEABLE_OUTPUT, FlatpakHost.command("sh", "-c", ON_HOST, "pcpanel", String.valueOf(pid))).stdout();
            return StringUtils.substringAfterLast("/" + ObjectUtils.getIfNull(lines.isEmpty() ? null : lines.getFirst(), ""), "/").strip();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("Could not ask the host for process {}", pid, e);
        }
        return "";
    }
}
