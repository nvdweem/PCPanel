package com.getpcpanel.picker;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.sun.jna.Platform;

/**
 * Entry point of the picker window: the application's own executable started with {@link #ARG}, showing a short list
 * to choose from in a small native window — a Win32 list box on Windows, a GTK list box on Linux, AppKit buttons on
 * macOS. Like the app window it never boots Quarkus ({@link com.getpcpanel.Main} hands over before anything else
 * runs), so a toolkit that fails or ends the process with the display (GTK does) cannot take the application with it.
 *
 * <p>{@link PickerWindowService} drives it over stdin and reads its answer from stdout, as {@link PickerProtocol}
 * describes. The process ends when its window closes. Diagnostics go to stderr, which the application writes to
 * {@code logs/picker.log}.
 */
public final class PickerMain {
    public static final String ARG = "picker";
    /** Exit status of a window that cannot be shown on this system. */
    public static final int EXIT_UNAVAILABLE = 3;
    private static final int EXIT_USAGE = 2;

    private PickerMain() {
    }

    @SuppressWarnings("CallToSystemExit")
    public static void main(String... args) {
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        var output = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        System.exit(run(input, output, PickerMain::createBackend));
    }

    /** Reads the model, then runs the window from {@code backends} while a background thread feeds it the commands. */
    static int run(BufferedReader input, PrintStream output, Supplier<PickerBackend> backends) {
        PickerModel model;
        try {
            model = PickerProtocol.readModel(input);
        } catch (IOException e) {
            model = null;
        }
        if (model == null) {
            log("No picker on stdin");
            return EXIT_USAGE;
        }
        try {
            var window = backends.get();
            if (window == null) {
                log("No picker window on this platform");
                return EXIT_UNAVAILABLE;
            }
            var reader = new Thread(() -> readCommands(input, window), "Picker input");
            reader.setDaemon(true);
            reader.start();
            return window.run(model, new Reporter(output));
        } catch (Throwable t) { // NOSONAR - anything that keeps the window from showing: the application does without
            log("The picker window failed: " + t);
            t.printStackTrace();
            return EXIT_UNAVAILABLE;
        }
    }

    private static @Nullable PickerBackend createBackend() {
        if (Platform.isWindows()) {
            return new Win32Picker();
        }
        if (Platform.isLinux()) {
            return new GtkPicker();
        }
        if (Platform.isMac()) {
            return new MacPicker();
        }
        return null;
    }

    /**
     * Follows the application's commands until its input ends. An icon line is handed to a thread of its own to decode,
     * so a highlight read after it is applied at once rather than after the icon's PNG.
     */
    static void readCommands(BufferedReader input, PickerBackend window) {
        var icons = new LinkedBlockingQueue<String>();
        var decoder = new Thread(() -> decodeIcons(icons, window), "Picker icons");
        decoder.setDaemon(true);
        decoder.start();
        try {
            String line;
            //noinspection NestedAssignment
            while ((line = input.readLine()) != null) {
                var command = PickerProtocol.command(line);
                if (PickerProtocol.HIGHLIGHT.equals(command)) {
                    PickerTrace.event("window: read highlight " + PickerProtocol.argument(line));
                    PickerProtocol.index(PickerProtocol.argument(line)).ifPresent(window::highlight);
                } else if (PickerProtocol.ICON.equals(command)) {
                    PickerTrace.event("window: read icon " + PickerProtocol.argument(line).split(" ", 2)[0] + " (" + line.length() + " chars)");
                    icons.add(PickerProtocol.argument(line));
                } else if (PickerProtocol.CLOSE.equals(command)) {
                    window.close();
                }
            }
        } catch (IOException e) {
            log("Lost the connection to the application: " + e);
        }
        decoder.interrupt();
        window.close();
    }

    private static void decodeIcons(BlockingQueue<String> icons, PickerBackend window) {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                var line = icons.take();
                var started = System.nanoTime();
                var icon = PickerProtocol.icon(line);
                PickerTrace.event("window: decoded icon " + line.split(" ", 2)[0] + " in " + PickerTrace.since(started));
                if (icon != null) {
                    window.icon(icon.row(), icon.image());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void log(String message) {
        System.err.println(LocalDateTime.now() + " " + message);
    }

    /** Writes what the window reports; nothing after its choice or cancel, which is its last word. */
    static final class Reporter implements PickerListener {
        private final PrintStream output;
        private boolean done;

        Reporter(PrintStream output) {
            this.output = output;
        }

        @Override
        public synchronized void highlighted(int index) {
            if (!done) {
                output.println(PickerProtocol.HIGHLIGHT + ' ' + index);
            }
        }

        @Override
        public synchronized void chosen(int index) {
            if (!done) {
                done = true;
                output.println(PickerProtocol.CHOSEN + ' ' + index);
            }
        }

        @Override
        public synchronized void cancelled() {
            if (!done) {
                done = true;
                output.println(PickerProtocol.CANCEL);
            }
        }

        synchronized boolean done() {
            return done;
        }
    }
}
