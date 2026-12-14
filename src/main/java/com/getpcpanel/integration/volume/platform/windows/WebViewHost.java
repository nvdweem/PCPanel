package com.getpcpanel.integration.volume.platform.windows;

import java.io.File;
import java.util.Optional;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

/**
 * The app a WebView2 process belongs to. An app built on WebView2 (the new Microsoft Teams, WhatsApp, Outlook) plays
 * its web content's sound from Microsoft's shared {@code msedgewebview2.exe}, and WebView2 starts every one of those
 * processes with {@code --webview-exe-name=<the app's executable>}. Read from that, such a session belongs to the app
 * rather than to {@code msedgewebview2.exe}, which every WebView2 app shares.
 */
final class WebViewHost {
    private static final Pattern QUOTED = Pattern.compile("\"--webview-exe-name=([^\"]+)\"");
    private static final Pattern PLAIN = Pattern.compile("--webview-exe-name=([^\\s\"]+)");
    /** WebView2 runs its browser process under the app and the helpers under that one: the app is two levels up. */
    private static final int MAX_DEPTH = 6;

    private WebViewHost() {
    }

    /** The executable name of the app a process with this command line runs for; null when it is no WebView2 process. */
    @Nullable
    static String nameIn(@Nullable String commandLine) {
        if (commandLine == null) {
            return null;
        }
        var quoted = QUOTED.matcher(commandLine);
        var plain = PLAIN.matcher(commandLine);
        var name = quoted.find() ? quoted.group(1) : plain.find() ? plain.group(1) : null;
        return StringUtils.isBlank(name) ? null : new File(name.trim()).getName();
    }

    /**
     * The app's executable: the ancestor of {@code pid} by that name, with its full path, so it compares equal to the
     * same app found as the focused window; just the name when no ancestor has it (the app has exited meanwhile).
     */
    static File locate(int pid, String name) {
        var current = ProcessHandle.of(pid);
        for (var depth = 0; depth < MAX_DEPTH && current.isPresent(); depth++) {
            current = current.flatMap(ProcessHandle::parent);
            var command = current.flatMap(p -> p.info().command());
            if (command.map(c -> StringUtils.equalsIgnoreCase(new File(c).getName(), name)).orElse(false)) {
                return new File(command.get());
            }
        }
        return new File(name);
    }

    static Optional<File> of(int pid, @Nullable String commandLine) {
        return Optional.ofNullable(nameIn(commandLine)).map(name -> locate(pid, name));
    }
}
