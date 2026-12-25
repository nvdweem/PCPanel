package com.getpcpanel.device.provider.pcpanel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.rest.model.dto.PanelAccessDto;
import com.getpcpanel.rest.model.dto.PanelAllowDto.Outcome;
import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Tells a PCPanel that isn't plugged in from one Linux won't let this user open. The kernel lists every HID device in
 * {@code /sys/class/hidraw}, whatever the permissions on its {@code /dev/hidrawN} node. Checking the node rather than
 * the udev rule's file also covers a rule that isn't applied yet, and the Flatpak, where the host's {@code /etc} is
 * hidden but both of these are visible.
 *
 * <p>{@link #allow} gives the user access: it writes the udev rule as root through {@code pkexec}, which shows the
 * desktop's own password dialog. {@link DeviceScanner} keeps retrying a panel it could not open, so it connects by itself
 * afterwards.
 */
@Log4j2
@ApplicationScoped
public class LinuxPanelAccess {
    private static final Path SYS_HIDRAW = Path.of("/sys/class/hidraw");
    private static final Path DEV = Path.of("/dev");
    /** The rules of packaging/linux/70-pcpanel.rules on one line, as in the command the UI and the website show. */
    static final String RULE = "KERNEL==\"hidraw*\", ATTRS{idVendor}==\"04d8|0483\", ATTRS{idProduct}==\"eb52|a3c4|a3c5\", TAG+=\"uaccess\"";
    /** Runs as root with the rule as {@code $1}. The file is written anew each time, so allowing twice changes nothing. */
    static final String SCRIPT = """
            set -e
            umask 022
            mkdir -p /etc/udev/rules.d
            printf '%s\\n' "$1" > /etc/udev/rules.d/70-pcpanel.rules
            udevadm control --reload-rules
            udevadm trigger --subsystem-match=hidraw
            """;
    /** Long enough to look up and type a password. */
    private static final Duration PASSWORD_TIMEOUT = Duration.ofMinutes(5);
    /** What pkexec exits with when the dialog was closed. */
    private static final int DISMISSED = 126;

    private final AtomicBoolean asking = new AtomicBoolean();
    @Inject ProcessHelper processes;

    /** Asks for the user's password and gives them access. Blocks until the dialog is answered; one dialog at a time. */
    public Outcome allow() {
        if (!SystemUtils.IS_OS_LINUX || !asking.compareAndSet(false, true)) {
            return Outcome.failed;
        }
        try {
            var result = processes.run(PASSWORD_TIMEOUT, FlatpakHost.command("pkexec", "/bin/sh", "-c", SCRIPT, "pcpanel-access", RULE));
            if (result.succeeded()) {
                log.info("Gave this user access to the PCPanel");
                return Outcome.allowed;
            }
            if (!result.timedOut() && result.exitCode() == DISMISSED) {
                return Outcome.canceled;
            }
            log.warn("Could not give access to the PCPanel (timed out: {}, exit code {}): {}", result.timedOut(), result.exitCode(), String.join(" ", result.stderr()));
        } catch (IOException e) {
            log.warn("Could not give access to the PCPanel: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            asking.set(false);
        }
        return Outcome.failed;
    }

    public PanelAccessDto read() {
        return SystemUtils.IS_OS_LINUX
                ? read(SYS_HIDRAW, node -> Files.isReadable(DEV.resolve(node)) && Files.isWritable(DEV.resolve(node)))
                : new PanelAccessDto(false, false);
    }

    static PanelAccessDto read(Path sysHidraw, Predicate<String> canOpen) {
        if (!Files.isDirectory(sysHidraw)) {
            return new PanelAccessDto(false, false);
        }
        try (var entries = Files.list(sysHidraw)) {
            var panels = entries.filter(LinuxPanelAccess::isPanel).map(entry -> entry.getFileName().toString()).toList();
            return new PanelAccessDto(!panels.isEmpty(), !panels.stream().allMatch(canOpen));
        } catch (IOException e) {
            log.debug("Could not list {}", sysHidraw, e);
            return new PanelAccessDto(false, false);
        }
    }

    /** The {@code uevent} file names the device as {@code HID_ID=<bus>:<vendor>:<product>}, the last two as 8 hex digits. */
    private static boolean isPanel(Path entry) {
        try {
            var id = StreamEx.of(Files.readAllLines(entry.resolve("device/uevent"))).findFirst(line -> line.startsWith("HID_ID=")).orElse("");
            var vidPid = StringUtils.substringAfter(id, ":").toUpperCase(Locale.ROOT);
            return StreamEx.of(DeviceType.ALL).anyMatch(type -> "%08X:%08X".formatted(type.getVid(), type.getPid()).equals(vidPid));
        } catch (IOException e) {
            return false; // Unplugged while looking.
        }
    }
}
