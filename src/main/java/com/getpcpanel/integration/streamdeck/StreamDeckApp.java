package com.getpcpanel.integration.streamdeck;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.util.io.FileUtil;
import com.getpcpanel.util.os.ProcessHelper;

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

    public Found find() {
        if (!SystemUtils.IS_OS_WINDOWS) {
            return new Found(false, Optional.empty());
        }
        var app = StreamEx.of(ProcessHandle.allProcesses())
                          .flatMap(process -> process.info().command().stream())
                          .map(Path::of)
                          .findFirst(path -> path.endsWith(APP));
        var folder = app.map(Path::getParent).orElseGet(StreamDeckApp::defaultFolder);
        return new Found(app.isPresent(), Optional.of(folder.resolve(SERVER)).filter(Files::isRegularFile));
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
