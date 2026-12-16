package com.getpcpanel.picker;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * A timeline of a picker session, for finding where a delay comes from: each step from a dial reading in the
 * application to a row painted in the window, with the time it happened. Off unless {@value #MARKER} exists in the data
 * folder; the application then tells the window to trace too ({@code trace} line). Every line carries the wall-clock
 * time to the microsecond, so the application's log and {@code picker.log} line up.
 */
public final class PickerTrace {
    public static final String MARKER = "picker-trace.on";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSSSSS");

    private static volatile boolean on;
    private static volatile Consumer<String> sink = PickerMain::log;

    private PickerTrace() {
    }

    /** Whether a session traces: in the application, whether the marker exists in {@code root}. */
    public static boolean enabledIn(Path root) {
        return Files.exists(root.resolve(MARKER));
    }

    /** Turns tracing on or off, writing to {@code to}. */
    public static void set(boolean enabled, Consumer<String> to) {
        sink = to;
        on = enabled;
    }

    public static boolean on() {
        return on;
    }

    /** Records {@code event} when tracing. */
    public static void event(String event) {
        if (on) {
            sink.accept("TRACE " + LocalTime.now().format(TIME) + ' ' + event);
        }
    }

    /** Milliseconds since {@code startNanos}, to a tenth. */
    public static String since(long startNanos) {
        return String.format("%.1f ms", (System.nanoTime() - startNanos) / 1_000_000.0);
    }
}
