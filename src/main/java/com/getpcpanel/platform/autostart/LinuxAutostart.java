package com.getpcpanel.platform.autostart;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.Main;
import com.getpcpanel.rest.model.dto.AutostartStateDto;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Starts PCPanel at login through an XDG autostart entry, {@code ~/.config/autostart/com.getpcpanel.PCPanel.desktop}.
 * That is also the name a desktop's own autostart settings give it, so both edit the same registration. The
 * {@code pcpanel.desktop} name comes from hand-written entries; it counts as a registration, and is replaced or removed
 * along with ours.
 *
 * <p>The entry starts what is running now: the Flatpak, the {@code .AppImage} file, or the native executable. An AppImage
 * is one file people move around, so an entry of ours whose executable is gone is pointed at the running one on startup.
 *
 * <p>In the Flatpak the folder is the host's, through the manifest's {@code xdg-config/autostart} grant. Without that
 * grant a write would land in the sandbox's throwaway home, so it is then not supported.
 */
@Log4j2
@ApplicationScoped
public class LinuxAutostart implements Autostart {
    static final String FILE_NAME = "com.getpcpanel.PCPanel.desktop";
    static final String HAND_WRITTEN_NAME = "pcpanel.desktop";
    /** Holds the plain path of the executable, and marks the entry as written by PCPanel. */
    private static final String EXECUTABLE_KEY = "X-PCPanel-Executable";
    private static final Path FLATPAK_INFO = Path.of("/.flatpak-info");

    /** How this install is started: the {@code Exec} command, and the executable's path unless it is a Flatpak. */
    record Launch(String exec, @Nullable String executable) {
        static Launch flatpak(String appId) {
            return new Launch("flatpak run " + appId, null);
        }

        static Launch file(String path) {
            return new Launch(quote(path), path);
        }
    }

    private final Path dir;
    /** Empty when this build can't be registered. */
    private final Optional<Launch> launch;

    @Inject
    public LinuxAutostart() {
        this(autostartDir(System.getenv()), SystemUtils.IS_OS_LINUX ? detectLaunch() : Optional.empty());
    }

    LinuxAutostart(Path dir, Optional<Launch> launch) {
        this.dir = dir;
        this.launch = launch;
    }

    void onStart(@Observes StartupEvent event) {
        launch.ifPresent(this::repairMovedExecutable);
    }

    @Override
    public AutostartStateDto state() {
        var enabled = launch.isPresent() && (isActive(dir.resolve(FILE_NAME)) || isActive(dir.resolve(HAND_WRITTEN_NAME)));
        return new AutostartStateDto(launch.isPresent(), enabled);
    }

    @Override
    public void set(boolean enabled) {
        var target = launch.orElseThrow(() -> new AutostartException("Starting automatically can only be changed in an installed PCPanel."));
        try {
            if (enabled) {
                write(target);
                Files.deleteIfExists(dir.resolve(HAND_WRITTEN_NAME));
                log.info("Registered PCPanel to start at login: {}", target.exec());
            } else {
                Files.deleteIfExists(dir.resolve(FILE_NAME));
                Files.deleteIfExists(dir.resolve(HAND_WRITTEN_NAME));
                log.info("Removed the start-at-login registration");
            }
        } catch (IOException e) {
            log.warn("Could not change the autostart entry in {}", dir, e);
            throw new AutostartException("The autostart entry in " + dir + " could not be " + (enabled ? "written." : "removed."));
        }
    }

    private void repairMovedExecutable(Launch target) {
        var file = dir.resolve(FILE_NAME);
        var registered = read(file).get(EXECUTABLE_KEY);
        if (target.executable() == null || registered == null || !isActive(file) || Files.exists(Path.of(registered))) {
            return;
        }
        try {
            write(target);
            log.info("PCPanel moved from {}; it now starts at login from {}", registered, target.executable());
        } catch (IOException e) {
            log.warn("Could not update the autostart entry {}", file, e);
        }
    }

    private void write(Launch target) throws IOException {
        Files.createDirectories(dir);
        var entry = """
                [Desktop Entry]
                Type=Application
                Name=PCPanel
                Comment=Physical controls for the sound and apps on your PC
                Exec=%s %s
                Icon=com.getpcpanel.PCPanel
                Terminal=false
                X-GNOME-Autostart-enabled=true
                """.formatted(target.exec(), Main.AUTOSTART_ARG);
        if (target.executable() != null) {
            entry += EXECUTABLE_KEY + "=" + target.executable() + "\n";
        }
        Files.writeString(dir.resolve(FILE_NAME), entry);
    }

    /** Whether the entry exists and the desktop's settings haven't switched it off. */
    private static boolean isActive(Path file) {
        var entry = read(file);
        return !entry.isEmpty()
                && !"true".equalsIgnoreCase(entry.get("Hidden"))
                && !"false".equalsIgnoreCase(entry.get("X-GNOME-Autostart-enabled"));
    }

    /** The keys of the {@code [Desktop Entry]} group; empty when there is no readable entry. */
    private static Map<String, String> read(Path file) {
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        try {
            return group(Files.readAllLines(file), "[Desktop Entry]");
        } catch (IOException e) {
            log.warn("Could not read {}: {}", file, e.toString());
            return Map.of();
        }
    }

    private static Map<String, String> group(List<String> lines, String header) {
        var result = new HashMap<String, String>();
        var inGroup = false;
        for (var raw : lines) {
            var line = raw.trim();
            if (line.startsWith("[")) {
                inGroup = header.equals(line);
            } else if (inGroup && !line.startsWith("#") && line.contains("=")) {
                result.put(StringUtils.substringBefore(line, "=").trim(), StringUtils.substringAfter(line, "=").trim());
            }
        }
        return result;
    }

    /**
     * An {@code Exec} argument in double quotes. The quoting rule escapes {@code " ` $ \} with a backslash, the string
     * type of the value then needs each backslash doubled, and {@code %} starts a field code unless doubled.
     */
    static String quote(String path) {
        return '"' + path.replaceAll("([\"`$\\\\])", "\\\\$1").replace("\\", "\\\\").replace("%", "%%") + '"';
    }

    /** The host's autostart folder: the sandbox has its own {@code XDG_CONFIG_HOME} and gets the host's separately. */
    static Path autostartDir(Map<String, String> env) {
        var configHome = env.get(StringUtils.isNotBlank(env.get("FLATPAK_ID")) ? "HOST_XDG_CONFIG_HOME" : "XDG_CONFIG_HOME");
        var config = StringUtils.isNotBlank(configHome) ? Path.of(configHome) : Path.of(env.getOrDefault("HOME", SystemUtils.USER_HOME), ".config");
        return config.resolve("autostart");
    }

    private static Optional<Launch> detectLaunch() {
        var env = System.getenv();
        var appId = env.get("FLATPAK_ID");
        if (StringUtils.isNotBlank(appId)) {
            return hasAutostartGrant() ? Optional.of(Launch.flatpak(appId)) : Optional.empty();
        }
        return isNativeImage() ? ProcessHandle.current().info().command().map(exe -> Launch.file(startedFile(exe, env))) : Optional.empty();
    }

    /**
     * The file the user starts: the {@code .AppImage} when {@code exe} runs from its mount, else {@code exe}. A program
     * started from another AppImage inherits that one's {@code APPIMAGE}, hence the check against {@code APPDIR}.
     */
    static String startedFile(String exe, Map<String, String> env) {
        var appImage = env.get("APPIMAGE");
        var mount = env.get("APPDIR");
        return StringUtils.isNoneBlank(appImage, mount) && Path.of(exe).startsWith(mount) ? appImage : exe;
    }

    private static boolean hasAutostartGrant() {
        try {
            return grantsAutostart(Files.readAllLines(FLATPAK_INFO));
        } catch (IOException e) {
            log.warn("Could not read {}: {}", FLATPAK_INFO, e.toString());
            return false;
        }
    }

    static boolean grantsAutostart(List<String> flatpakInfo) {
        var filesystems = StringUtils.split(group(flatpakInfo, "[Context]").getOrDefault("filesystems", ""), ';');
        return List.of(filesystems).stream().anyMatch(fs -> List.of("xdg-config/autostart", "xdg-config/autostart:create").contains(fs));
    }

    @SuppressWarnings("AccessOfSystemProperties")
    private static boolean isNativeImage() {
        return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
    }
}
