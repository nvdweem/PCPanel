package com.getpcpanel.platform.process;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.rest.model.dto.GnomeFocusDto;
import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Installs PCPanel's GNOME Shell extension ({@code src/main/resources/gnome-extension/}) for this user, which GNOME loads
 * at the next login. Everything runs through host commands, so it is the same from the Flatpak. Only the user installs it;
 * an installed copy follows the version PCPanel comes with.
 */
@Log4j2
@LinuxBuild
@ApplicationScoped
public class GnomeExtension {
    static final String UUID = "focused-window@pcpanel.app";
    /** The GNOME versions in the extension's {@code metadata.json}. */
    static final int OLDEST = 45;
    static final int NEWEST = 51;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String FOLDER = "d=\"${XDG_DATA_HOME:-$HOME/.local/share}/gnome-shell/extensions/" + UUID + "\"\n";
    static final String INSTALL = "set -e\n" + FOLDER + """
            mkdir -p "$d"
            printf '%s' "$1" > "$d/metadata.json"
            printf '%s' "$2" > "$d/extension.js"
            """;
    /** The file that lets the extension give the titles of all windows; the extension looks for it with every question. */
    static final String ALLOW_TITLES = FOLDER + """
            if [ "$1" = true ]; then
              [ ! -f "$d/extension.js" ] || : > "$d/window-titles-allowed"
            else
              rm -f "$d/window-titles-allowed"
            fi
            """;
    static final String REMOVE = FOLDER + """
            rm -f "$d/metadata.json" "$d/extension.js" "$d/window-titles-allowed"
            rmdir "$d"
            """;
    private static final String READ = FOLDER + "cat \"$d/metadata.json\" \"$d/extension.js\"";
    private static final Pattern VERSION = Pattern.compile("GNOME Shell (\\d+)");
    private static final Pattern TEXTS = Pattern.compile("(@as )?\\[(?:'[^'\\\\]*'(?:, '[^'\\\\]*')*)?]");
    private static final Pattern TEXT = Pattern.compile("'([^']*)'");

    @Inject ProcessHelper processes;
    @Inject GnomeFocus focus;
    @Inject SaveService save;
    /** What the extension was told last; null when that is unknown. */
    @Nullable private volatile Boolean titlesAllowed;

    void followVersion(@Observes StartupEvent event) {
        if (GnomeFocus.isSession()) {
            Thread.ofVirtual().name("gnome-extension").start(() -> {
                try {
                    allowTitles();
                    var installed = installed();
                    if (installed != null && !installed.equals(lines(metadata() + script()))) {
                        writeFiles();
                        log.info("Updated the GNOME Shell extension; GNOME uses it from the next login");
                    }
                } catch (IOException e) {
                    log.warn("Could not update the GNOME Shell extension: {}", e.getMessage());
                }
            });
        }
    }

    void onSave(@Observes SaveEvent event) {
        if (GnomeFocus.isSession()) {
            Thread.ofVirtual().name("gnome-extension-titles").start(() -> {
                try {
                    allowTitles();
                } catch (IOException e) {
                    log.warn("Could not tell the GNOME Shell extension about window titles: {}", e.getMessage());
                }
            });
        }
    }

    /** Passes on the setting as it is now, so the last of several quick changes counts. */
    synchronized void allowTitles() throws IOException {
        var allowed = save.get().isWindowTitles();
        if (!Boolean.valueOf(allowed).equals(titlesAllowed)) {
            run("sh", "-c", ALLOW_TITLES, "pcpanel", String.valueOf(allowed));
            titlesAllowed = allowed;
        }
    }

    public GnomeFocusDto state() {
        if (!GnomeFocus.isSession()) {
            return new GnomeFocusDto(false, false, false, null);
        }
        try {
            return new GnomeFocusDto(true, installed() != null, focus.isRunning(), unsupported());
        } catch (IOException e) {
            return new GnomeFocusDto(true, false, focus.isRunning(), e.getMessage());
        }
    }

    public void install() throws IOException {
        var unsupported = unsupported();
        if (unsupported != null) {
            throw new IOException(unsupported);
        }
        writeFiles();
        titlesAllowed = null; // removing the extension took the file along
        allowTitles();
        change("disabled-extensions", false);
        change("enabled-extensions", true);
        log.info("Installed the GNOME Shell extension");
    }

    public void remove() throws IOException {
        change("enabled-extensions", false);
        run("sh", "-c", REMOVE);
        log.info("Removed the GNOME Shell extension");
    }

    private void writeFiles() throws IOException {
        run("sh", "-c", INSTALL, "pcpanel", metadata(), script());
    }

    /** The lines of the installed files; null when it is not installed. */
    @Nullable
    private List<String> installed() throws IOException {
        var result = execute("sh", "-c", READ);
        return result.succeeded() ? result.stdout() : null;
    }

    @Nullable
    private String unsupported() throws IOException {
        var version = VERSION.matcher(String.join(" ", execute("gnome-shell", "--version").stdout()));
        if (version.find()) {
            var major = Integer.parseInt(version.group(1));
            if (major < OLDEST || major > NEWEST) {
                return "This works with GNOME " + OLDEST + " to " + NEWEST + ". You have GNOME " + major + ".";
            }
        }
        return null;
    }

    /** Adds the extension to one of GNOME's lists of extensions, or takes it out. */
    private void change(String key, boolean listed) throws IOException {
        var before = run("gsettings", "get", "org.gnome.shell", key);
        var after = listWith(before, listed);
        if (after != null) {
            run("gsettings", "set", "org.gnome.shell", key, after);
        }
    }

    /** The list with or without the extension; null when it is so already. Refuses a list it can't read, so no entry gets lost. */
    @Nullable
    static String listWith(String list, boolean listed) throws IOException {
        if (!TEXTS.matcher(list).matches()) {
            throw new IOException("GNOME's list of extensions could not be read");
        }
        var ids = new ArrayList<String>();
        var m = TEXT.matcher(list);
        while (m.find()) {
            ids.add(m.group(1));
        }
        if (ids.contains(UUID) == listed) {
            return null;
        }
        if (listed) {
            ids.add(UUID);
        } else {
            ids.removeIf(UUID::equals);
        }
        return ids.isEmpty() ? "@as []" : StreamEx.of(ids).joining("', '", "['", "']");
    }

    private String run(String... command) throws IOException {
        var result = execute(command);
        if (!result.succeeded()) {
            throw new IOException(StringUtils.defaultIfBlank(String.join(" ", result.stderr()), command[0] + " failed"));
        }
        return String.join("\n", result.stdout()).strip();
    }

    private ProcessHelper.Result execute(String... command) throws IOException {
        try {
            return processes.run(TIMEOUT, ProcessHelper.PARSEABLE_OUTPUT, FlatpakHost.command(command));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    static String metadata() throws IOException {
        return resource("metadata.json");
    }

    static String script() throws IOException {
        return resource("extension.js");
    }

    private static List<String> lines(String text) {
        return text.lines().toList();
    }

    private static String resource(String name) throws IOException {
        try (var in = GnomeExtension.class.getResourceAsStream("/gnome-extension/" + name)) {
            if (in == null) {
                throw new IOException("PCPanel's GNOME Shell extension is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
