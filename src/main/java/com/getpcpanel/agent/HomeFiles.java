package com.getpcpanel.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Objects;

import javax.annotation.Nullable;

import com.getpcpanel.util.os.FlatpakHost;
import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Text files in the user's home folder, by their path in it. The Flatpak has no access to that folder, so there a shell on
 * the host reads and writes them.
 */
@ApplicationScoped
public class HomeFiles {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final int ABSENT = 3;
    private static final String READ = "f=\"$HOME/$1\"; [ -f \"$f\" ] || exit " + ABSENT + "; cat \"$f\"";
    /** Next to the file itself, also when a link leads to it, so replacing it is one step; the file keeps its permissions. */
    private static final String WRITE = """
            set -e; umask 077; f="$HOME/$1"; [ -e "$f" ] && f=$(readlink -f "$f")
            t=$(mktemp "$f.XXXXXX"); trap 'rm -f "$t"' EXIT; cat > "$t"; [ -e "$f" ] && chmod --reference="$f" "$t"; mv "$t" "$f\"""";

    private final ProcessHelper processes;
    @Nullable private final Path home;

    @Inject
    public HomeFiles(ProcessHelper processes) {
        this(processes, FlatpakHost.inSandbox() ? null : Path.of(System.getProperty("user.home")));
    }

    /** {@code home} null goes through a shell on the host. */
    HomeFiles(ProcessHelper processes, @Nullable Path home) {
        this.processes = processes;
        this.home = home;
    }

    boolean exists(String path) throws IOException {
        return home == null ? shell("[ -e \"$HOME/$1\" ]", path, null).exitCode() == 0 : Files.exists(home.resolve(path));
    }

    /** The file's text; null when there is no such file. */
    @Nullable
    String read(String path) throws IOException {
        if (home != null) {
            var file = home.resolve(path);
            return Files.isRegularFile(file) ? Files.readString(file) : null;
        }
        var result = shell(READ, path, null);
        if (result.exitCode() == ABSENT) {
            return null;
        }
        if (!result.succeeded()) {
            throw new IOException("Unable to read " + path);
        }
        return String.join("\n", result.stdout()) + "\n";
    }

    /** Replaces the file in one step, unless it is no longer {@code expected}: its own app may write it at any time. */
    void write(String path, @Nullable String expected, String text) throws IOException {
        if (!Objects.equals(read(path), expected)) {
            throw new IOException(path + " changed meanwhile");
        }
        if (home == null) {
            if (!shell(WRITE, path, text.getBytes(StandardCharsets.UTF_8)).succeeded()) {
                throw new IOException("Unable to write " + path);
            }
            return;
        }
        var file = home.resolve(path);
        if (Files.exists(file)) {
            file = file.toRealPath();
        }
        var next = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(next, text);
            if (Files.exists(file) && Files.getFileStore(file).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(next, Files.getPosixFilePermissions(file));
            }
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(next);
        }
    }

    private ProcessHelper.Result shell(String script, String path, @Nullable byte[] input) throws IOException {
        var command = FlatpakHost.command("sh", "-c", script, "pcpanel", path);
        try {
            return input == null ? processes.run(TIMEOUT, command) : processes.runWithInput(TIMEOUT, input, command);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }
}
