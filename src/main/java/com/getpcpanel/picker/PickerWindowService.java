package com.getpcpanel.picker;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.util.concurrent.AppThreads;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.io.FileUtil;
import com.getpcpanel.util.os.ProcessHelper;
import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.User32;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Opens picker windows: this application's own executable started again as {@link PickerMain}, a process that shows
 * one short list and nothing more. At most one is open at a time; opening another closes the previous one.
 */
@Log4j2
@ApplicationScoped
public class PickerWindowService {
    /** A highlight that waits longer than this to be sent is logged. */
    private static final long SLOW_HIGHLIGHT_NANOS = 30_000_000;
    @Inject ProcessHelper processes;
    @Inject FileUtil fileUtil;

    private @Nullable ChildPicker open;

    /** An open picker window. */
    public interface Picker {
        /** Moves the highlight to row {@code index}. */
        void highlight(int index);

        /** Gives row {@code row} its icon. */
        void icon(int row, ArgbImage image);

        /** Closes the window; its listener hears nothing more. */
        void close();
    }

    /**
     * Opens a window on {@code model}. {@code listener} is called on a thread of the picker's own, and hears
     * {@link PickerListener#unavailable()} when the window cannot be shown here.
     */
    public synchronized Picker open(PickerModel model, PickerListener listener) throws IOException {
        if (open != null) {
            open.close();
        }
        var logs = fileUtil.getRoot().toPath().resolve("logs");
        Files.createDirectories(logs);
        var process = processes.startInteractive(logs.resolve("picker.log").toFile(), command());
        if (SystemUtils.IS_OS_WINDOWS) {
            // Windows only lets the process the user last used bring a window to the front; pass that on.
            Function.getFunction("user32", "AllowSetForegroundWindow").invokeInt(new Object[] { (int) process.pid() });
        }
        PickerTrace.set(PickerTrace.enabledIn(fileUtil.getRoot().toPath()), line -> log.info(line));
        PickerTrace.event("app: started the window process (pid " + process.pid() + ")");
        var picker = new ChildPicker(process, listener);
        open = picker;
        if (PickerTrace.on()) {
            picker.send(PickerProtocol.TRACE);
        }
        if (!picker.sendAll(PickerProtocol.encode(model))) {
            picker.close();
            throw new IOException("The picker window did not take its rows");
        }
        PickerTrace.event("app: sent the model (" + model.items().size() + " rows)");
        picker.startWriting();
        AppThreads.named("Picker window", true, picker::readAnswers).start();
        log.debug("Opened a picker window (pid {}) with {} rows", process.pid(), model.items().size());
        return picker;
    }

    /** The window closes with the application. */
    void onShutdown(@Observes ShutdownEvent event) {
        synchronized (this) {
            if (open != null) {
                open.close();
                open = null;
            }
        }
    }

    /**
     * The command that starts the picker: the native executable with {@link PickerMain#ARG}, or on the JVM (dev mode) a
     * JVM running {@link PickerMain} with JNA, the only library it needs, on its class path.
     */
    private static String[] command() throws IOException {
        var self = ProcessHandle.current().info().command().orElseThrow(() -> new IOException("Unknown executable"));
        if ("runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"))) {
            return new String[] { self, PickerMain.ARG };
        }
        var classPath = new ArrayList<String>();
        for (var type : List.of(PickerMain.class, Native.class, User32.class)) {
            try {
                classPath.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
            } catch (Exception e) {
                throw new IOException("Cannot locate " + type.getName() + " for the picker window", e);
            }
        }
        var command = new ArrayList<>(List.of(self, "--enable-native-access=ALL-UNNAMED"));
        if (SystemUtils.IS_OS_MAC) {
            command.add("-XstartOnFirstThread"); // AppKit only runs on the process's first thread.
        }
        command.addAll(List.of("-cp", String.join(File.pathSeparator, classPath), PickerMain.class.getName()));
        return command.toArray(String[]::new);
    }

    /**
     * One picker process. Its model is written before anything else; after that a writer thread sends the lines, the
     * newest highlight always ahead of any icon line still waiting, since a Windows pipe holds only a few kilobytes and
     * a turn of the dial must not wait behind the icons.
     */
    private final class ChildPicker implements Picker {
        private final Process process;
        private final PickerListener listener;
        private final Writer input;
        private volatile boolean closed;
        private boolean answered;
        // Guarded by outbox.
        private final Deque<String> outbox = new ArrayDeque<>();
        private @Nullable String pendingHighlight;
        private long highlightQueued;
        private boolean closing;
        private boolean writing;

        ChildPicker(Process process, PickerListener listener) {
            this.process = process;
            this.listener = listener;
            input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
        }

        @Override
        public void highlight(int index) {
            synchronized (outbox) {
                if (!closing) {
                    if (pendingHighlight == null) {
                        highlightQueued = System.nanoTime();
                    }
                    pendingHighlight = PickerProtocol.HIGHLIGHT + ' ' + index; // only the newest one matters
                    PickerTrace.event("app: queued highlight " + index);
                    outbox.notifyAll();
                }
            }
        }

        @Override
        public void icon(int row, ArgbImage image) {
            if (closed) {
                return;
            }
            var line = PickerProtocol.icon(row, image);
            synchronized (outbox) {
                if (!closing) {
                    outbox.add(line);
                    outbox.notifyAll();
                    PickerTrace.event("app: queued icon " + row + " (" + line.length() + " chars, " + outbox.size() + " waiting)");
                }
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            boolean writerRuns;
            synchronized (outbox) {
                closing = true;
                pendingHighlight = null;
                outbox.clear();
                writerRuns = writing;
                outbox.notifyAll();
            }
            if (!writerRuns) {
                finish();
            }
            process.onExit().orTimeout(5, TimeUnit.SECONDS).exceptionally(timeout -> {
                ProcessHelper.stop(process);
                return process;
            });
            synchronized (PickerWindowService.this) {
                if (open == this) {
                    open = null;
                }
            }
        }

        /** Writes the model's lines, before the writer thread starts. */
        boolean sendAll(List<String> lines) {
            for (var line : lines) {
                if (!send(line)) {
                    return false;
                }
            }
            return true;
        }

        /** Starts the writer thread, which sends everything after the model. */
        void startWriting() {
            synchronized (outbox) {
                if (closing) {
                    return;
                }
                writing = true;
            }
            AppThreads.named("Picker window input", true, this::writeLines).start();
        }

        private void writeLines() {
            while (true) {
                String next;
                synchronized (outbox) {
                    while (pendingHighlight == null && outbox.isEmpty() && !closing) {
                        try {
                            outbox.wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    if (pendingHighlight != null) {
                        next = pendingHighlight;
                        pendingHighlight = null;
                        var waited = System.nanoTime() - highlightQueued;
                        if (waited > SLOW_HIGHLIGHT_NANOS) {
                            log.info("A picker highlight waited {} ms to be sent", waited / 1_000_000);
                        }
                    } else if (!outbox.isEmpty()) {
                        next = outbox.poll();
                    } else {
                        break;
                    }
                }
                var started = System.nanoTime();
                send(next);
                PickerTrace.event("app: wrote " + PickerProtocol.command(next) + ' ' + PickerProtocol.argument(next).split(" ", 2)[0] + " in " + PickerTrace.since(started));
            }
            finish();
        }

        /** Tells the window to close and ends its input, which closes it too. */
        private void finish() {
            send(PickerProtocol.CLOSE);
            try {
                input.close();
            } catch (IOException e) {
                log.trace("Closing the picker's input", e);
            }
        }

        boolean send(String line) {
            try {
                input.write(line);
                input.write('\n');
                input.flush();
                return true;
            } catch (IOException e) {
                log.debug("Could not reach the picker window", e);
                return false;
            }
        }

        void readAnswers() {
            try (var output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                //noinspection NestedAssignment
                while ((line = output.readLine()) != null) {
                    answer(line);
                }
            } catch (IOException e) {
                log.debug("Lost the picker window", e);
            }
            int status;
            try {
                status = process.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!answered && !closed) {
                if (status != 0) {
                    log.warn("The picker window could not be shown (exit status {}, see logs/picker.log)", status);
                    listener.unavailable();
                } else {
                    listener.cancelled();
                }
            }
            synchronized (PickerWindowService.this) {
                if (open == this) {
                    open = null;
                }
            }
        }

        private void answer(String line) {
            if (closed) {
                return;
            }
            var command = PickerProtocol.command(line);
            var index = PickerProtocol.index(PickerProtocol.argument(line));
            switch (command) {
                case PickerProtocol.HIGHLIGHT -> index.ifPresent(listener::highlighted);
                case PickerProtocol.CHOSEN -> {
                    if (index.isPresent()) {
                        answered = true;
                        listener.chosen(index.getAsInt());
                    }
                }
                case PickerProtocol.CANCEL -> {
                    answered = true;
                    listener.cancelled();
                }
                default -> log.debug("Picker window: {}", line);
            }
        }
    }
}
