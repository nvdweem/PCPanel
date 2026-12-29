package com.getpcpanel.integration.streamdeck;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.util.io.FileUtil;
import com.getpcpanel.util.os.ProcessHelper;
import com.getpcpanel.util.os.ProgramFiles;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/** The Stream Deck app on this computer and the MCP server it ships ({@code streamdeck-mcp.exe}, next to its own executable). */
@ApplicationScoped
public class StreamDeckApp {
    private static final String APP = "StreamDeck.exe";
    private static final String SERVER = "streamdeck-mcp.exe";

    @Inject ProcessHelper processes;
    @Inject FileUtil fileUtil;

    /** Whether the app runs, and whether its MCP server was found (beside the running app, else in the default folder). */
    public record Found(boolean running, Optional<Path> server) {
    }

    /**
     * Only an app installed under Program Files, where only administrators can write, counts: the server beside it is
     * started by PCPanel, and any program of the user can run a file of the app's name from a folder of its own.
     */
    public Found find() {
        if (!SystemUtils.IS_OS_WINDOWS) {
            return new Found(false, Optional.empty());
        }
        var running = installedFolder(StreamEx.of(ProcessHandle.allProcesses()).flatMap(process -> process.info().command().stream()), programFiles());
        var folder = running.map(Path::of).orElseGet(StreamDeckApp::defaultFolder);
        return new Found(running.isPresent(), Optional.of(folder.resolve(SERVER)).filter(Files::isRegularFile));
    }

    /** The folder of the first of the running {@code executables} that is the app and lies in one of {@code programFiles}. */
    static Optional<String> installedFolder(Stream<String> executables, List<String> programFiles) {
        var suffix = "\\" + APP;
        return StreamEx.of(executables)
                       .findFirst(path -> StringUtils.endsWithIgnoreCase(path, suffix) && ProgramFiles.contains(programFiles, path))
                       .map(path -> path.substring(0, path.length() - suffix.length()));
    }

    private static List<String> programFiles() {
        return StreamEx.of(ProgramFiles.folders()).append(StreamEx.ofNullable(System.getenv("ProgramFiles(x86)"))).toList();
    }

    private static Path defaultFolder() {
        return Path.of(StringUtils.defaultIfBlank(System.getenv("ProgramFiles"), "C:\\Program Files"), "Elgato", "StreamDeck");
    }

    /** Starts the MCP server. It exits by itself when its stdin closes, so it never outlives PCPanel. */
    public Process start(Path server) throws IOException {
        var logs = fileUtil.getRoot().toPath().resolve("logs");
        Files.createDirectories(logs);
        return processes.startInteractive(logs.resolve("streamdeck.log").toFile(), server.toString());
    }
}
