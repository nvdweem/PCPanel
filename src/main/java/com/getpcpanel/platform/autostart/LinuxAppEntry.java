package com.getpcpanel.platform.autostart;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import lombok.extern.log4j.Log4j2;

/**
 * PCPanel's entry in the desktop's list of apps, by which a Wayland desktop knows it. A package brings it along; an AppImage or a
 * loose executable has none until this makes one.
 */
@Log4j2
public final class LinuxAppEntry {
    public static final String APP_ID = "com.getpcpanel.PCPanel";
    private static final String FILE = "applications/" + APP_ID + ".desktop";
    /** Marks an entry made here, which follows the executable when that moves. */
    private static final String EXECUTABLE_KEY = "X-PCPanel-Executable";

    private LinuxAppEntry() {
    }

    /** Makes the entry when there is none, or when the executable of ours has moved. */
    public static void ensure() {
        if (!LinuxAutostart.isNativeImage()) {
            return; // a build from the sources runs in Java, which is no way for a user to start it
        }
        var env = System.getenv();
        var executable = ProcessHandle.current().info().command().map(exe -> LinuxAutostart.startedFile(exe, env));
        try {
            if (executable.isPresent()) {
                ensure(userDir(env), systemDirs(env), executable.get());
            }
        } catch (IOException e) {
            log.warn("Could not add PCPanel to the desktop's apps", e);
        }
    }

    static void ensure(Path userDir, List<Path> systemDirs, String executable) throws IOException {
        var own = userDir.resolve(FILE);
        var line = EXECUTABLE_KEY + "=" + executable;
        if (Files.exists(own)) {
            var lines = Files.readAllLines(own);
            if (lines.contains(line) || lines.stream().noneMatch(existing -> existing.startsWith(EXECUTABLE_KEY + "="))) {
                return;
            }
        } else if (systemDirs.stream().anyMatch(dir -> Files.exists(dir.resolve(FILE)))) {
            return;
        }
        Files.createDirectories(own.getParent());
        Files.writeString(own, """
                [Desktop Entry]
                Type=Application
                Name=PCPanel
                Comment=Physical controls for the sound and apps on your PC
                Exec=%s
                Icon=%s
                Terminal=false
                Categories=AudioVideo;Audio;Utility;
                StartupNotify=false
                %s
                """.formatted(LinuxAutostart.quote(executable), APP_ID, line));
        log.info("Added PCPanel to the desktop's apps: {}", own);
    }

    private static Path userDir(Map<String, String> env) {
        var home = env.get("XDG_DATA_HOME");
        return StringUtils.isNotBlank(home) ? Path.of(home) : Path.of(env.getOrDefault("HOME", SystemUtils.USER_HOME), ".local", "share");
    }

    private static List<Path> systemDirs(Map<String, String> env) {
        var dirs = StringUtils.defaultIfBlank(env.get("XDG_DATA_DIRS"), "/usr/local/share:/usr/share");
        return List.of(StringUtils.split(dirs, ':')).stream().map(Path::of).toList();
    }
}
