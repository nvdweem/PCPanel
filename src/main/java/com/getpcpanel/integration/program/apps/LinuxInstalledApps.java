package com.getpcpanel.integration.program.apps;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The desktop's applications: the {@code .desktop} files in the XDG data dirs and the Flatpak exports. They are read
 * by a shell on the host, which is where they live when PCPanel runs in the Flatpak sandbox.
 */
@Log4j2
@ApplicationScoped
@LinuxBuild
public class LinuxInstalledApps implements InstalledAppScanner {
    /** Starts a file in the listing, followed by the file's path on the same line. */
    static final String RECORD = "\u001e";
    /** Starts the line after a file whose command is a launcher script, with the program next to it that the script runs. */
    static final String PROGRAM = "\u001f";
    /** Prints each desktop file as a {@link #RECORD} line with its path and then its contents, user dirs first. */
    private static final String LIST_SCRIPT = """
            program() {
              e=$(sed -n '/^Exec=/{s/^Exec=//;s/"//g;s/ .*//;p;q;}' "$1")
              r=$(readlink -f "$(command -v "$e" 2>/dev/null)" 2>/dev/null)
              [ -f "$r" ] && [ "$(head -c2 "$r")" = '#!' ] || return 0
              n=$(sed -n 's|^ *exec .*"$HERE/\\([^"/]*\\)".*|\\1|p' "$r" | tail -n1)
              [ -n "$n" ] && printf '\\037%s\n' "$n"
            }
            IFS=:
            for d in "${XDG_DATA_HOME:-$HOME/.local/share}" ${XDG_DATA_DIRS:-/usr/local/share:/usr/share} \
                     "$HOME/.local/share/flatpak/exports/share" /var/lib/flatpak/exports/share; do
              for f in "$d"/applications/*.desktop; do
                [ -f "$f" ] && printf '\036%s\n' "$f" && cat "$f" && echo && program "$f"
              done
            done
            """;

    @Inject ProcessHelper processes;

    @Override
    public List<InstalledApp> scan() {
        try {
            var result = processes.run(Duration.ofSeconds(10), FlatpakHost.command("sh", "-c", LIST_SCRIPT));
            return fromListing(result.stdout());
        } catch (IOException e) {
            log.debug("Unable to list the desktop's applications", e);
            return List.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        }
    }

    /** The apps in a listing; of desktop files with the same id (file name), the first one counts. */
    static List<InstalledApp> fromListing(List<String> listing) {
        var files = new LinkedHashMap<String, List<String>>();
        var paths = new LinkedHashMap<String, String>();
        var programs = new HashMap<String, String>();
        String id = null;
        List<String> current = null;
        for (var line : listing) {
            if (line.startsWith(RECORD)) {
                var path = line.substring(RECORD.length());
                id = StringUtils.substringAfterLast("/" + path, "/");
                current = files.containsKey(id) ? new ArrayList<>() : files.computeIfAbsent(id, k -> new ArrayList<>());
                paths.putIfAbsent(id, path);
            } else if (current != null && line.startsWith(PROGRAM)) {
                programs.putIfAbsent(id, line.substring(PROGRAM.length()));
            } else if (current != null) {
                current.add(line);
            }
        }
        return files.entrySet().stream()
                    .map(e -> DesktopEntry.parse(paths.get(e.getKey()), e.getValue(), programs.get(e.getKey())))
                    .filter(Objects::nonNull)
                    .toList();
    }
}
