package com.getpcpanel.integration.volume.overlay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

import javax.annotation.Nullable;

import com.getpcpanel.integration.device.command.CommandShowVirtualDevice.Place;
import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Screen;
import com.getpcpanel.util.io.SafeFiles;

import lombok.extern.log4j.Log4j2;

/**
 * Where a virtual device opens on the screen, and where each was put last and in what size, in a file of its own: moving one
 * is no change to undo.
 */
@Log4j2
final class VirtualDevicePlace {
    private static final String FILE = "virtual-devices.properties";
    private static final float SAME_SIZE = 0.005f;

    /** The screen it opens on, and the middle it opens around; none for the middle of the screen. */
    record Spot(Screen screen, @Nullable Point middle) {
        /** Its place at this size: as near to where it is asked as leaves all of it in view. */
        Rect of(int width, int height) {
            var free = screen.free();
            var x = middle == null ? free.x() + (free.width() - width) / 2 : middle.x() - width / 2;
            var y = middle == null ? free.y() + (free.height() - height) / 2 : middle.y() - height / 2;
            return new Rect(within(x, free.x(), free.width() - width), within(y, free.y(), free.height() - height), width, height);
        }

        private static int within(int at, int from, int room) {
            return Math.clamp(at, from, from + Math.max(room, 0));
        }
    }

    private final Path file;

    VirtualDevicePlace(Path folder) {
        file = folder.resolve(FILE);
    }

    Spot spot(Place place, String device, PointerWindow window) throws Exception {
        var at = switch (place) {
            case mouse -> window.mouse();
            case last -> last(device);
            case middle -> null;
        };
        var screen = at == null ? Optional.<Screen>empty() : window.screenAt(at);
        return screen.isPresent() ? new Spot(screen.get(), at) : new Spot(window.primaryScreen(), null);
    }

    /** The middle of where this device was last. */
    @Nullable
    private Point last(String device) {
        var parts = parts(device);
        try {
            return parts.length >= 2 ? new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1])) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The size this device was dragged to when it opened in the size {@code asked}, else that size: another one asked for since counts again. */
    float size(String device, float asked) {
        var parts = parts(device);
        try {
            return parts.length == 4 && Math.abs(Float.parseFloat(parts[3]) - asked) < SAME_SIZE ? Float.parseFloat(parts[2]) : asked;
        } catch (NumberFormatException e) {
            return asked;
        }
    }

    private String[] parts(String device) {
        return read().getProperty(device, "").split(",");
    }

    /** Keeps where the device is now, and its size when that isn't the one it was asked to open in. */
    void keep(String device, Rect at, float size, float asked) {
        var all = read();
        var place = at.x() + at.width() / 2 + "," + (at.y() + at.height() / 2);
        all.setProperty(device, Math.abs(size - asked) < SAME_SIZE ? place : place + "," + size + "," + asked);
        try {
            var text = new StringBuilder();
            all.stringPropertyNames().stream().sorted().forEach(key -> text.append(key.replace(":", "\\:")).append('=').append(all.getProperty(key)).append('\n'));
            SafeFiles.replace(file, text.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Where the virtual device was could not be kept: {}", e.getMessage());
        }
    }

    private Properties read() {
        var all = new Properties();
        if (Files.exists(file)) {
            try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                all.load(in);
            } catch (IOException | IllegalArgumentException e) {
                log.debug("No places of virtual devices: {}", e.getMessage());
            }
        }
        return all;
    }
}
