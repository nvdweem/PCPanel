package com.getpcpanel.device.provider.pcpanel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Predicate;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.rest.model.dto.PanelAccessDto;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Tells a PCPanel that isn't plugged in from one Linux won't let this user open. The kernel lists every HID device in
 * {@code /sys/class/hidraw}, whatever the permissions on its {@code /dev/hidrawN} node. Checking the node rather than
 * the udev rule's file also covers a rule that isn't applied yet, and the Flatpak, where the host's {@code /etc} is
 * hidden but both of these are visible.
 */
@Log4j2
@ApplicationScoped
public class LinuxPanelAccess {
    private static final Path SYS_HIDRAW = Path.of("/sys/class/hidraw");
    private static final Path DEV = Path.of("/dev");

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
