package com.getpcpanel.picker;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.OptionalInt;

import javax.annotation.Nullable;

import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngDecoder;
import com.getpcpanel.util.image.PngEncoder;

/**
 * The lines the application and its picker window exchange, one message per line, UTF-8.
 *
 * <p>To the window (its stdin): {@code trace} to record a timeline ({@link PickerTrace}), {@code title <text>}, {@code hint <text>}, {@code item <m|-> <label>\t<detail>} per
 * row, then {@code show <row>} to open it with that row highlighted; once it shows, {@code highlight <row>},
 * {@code icon <row> <png, base64>} as each row's icon is found, and {@code close}. The end of the input closes the
 * window too. A window that draws no icons skips their lines.
 *
 * <p>From the window (its stdout): {@code highlight <row>} when the user moves the highlight in the window,
 * {@code chosen <row>} or {@code cancel}, the last line it writes.
 */
public final class PickerProtocol {
    static final String TRACE = "trace";
    static final String TITLE = "title";
    static final String HINT = "hint";
    static final String ITEM = "item";
    static final String SHOW = "show";
    static final String HIGHLIGHT = "highlight";
    static final String ICON = "icon";
    static final String CLOSE = "close";
    static final String CHOSEN = "chosen";
    static final String CANCEL = "cancel";

    private PickerProtocol() {
    }

    /** The lines that open a window on {@code model}. */
    public static List<String> encode(PickerModel model) {
        var lines = new ArrayList<String>();
        lines.add(TITLE + ' ' + clean(model.title()));
        lines.add(HINT + ' ' + clean(model.hint()));
        for (var item : model.items()) {
            lines.add(ITEM + ' ' + (item.marked() ? 'm' : '-') + ' ' + clean(item.label()) + '\t' + clean(item.detail()));
        }
        lines.add(SHOW + ' ' + model.highlight());
        return lines;
    }

    /** Reads the model the application sends, up to and including its {@code show} line; null when the input ends first. */
    @Nullable
    static PickerModel readModel(BufferedReader input) throws IOException {
        var title = "";
        var hint = "";
        var items = new ArrayList<PickerModel.Item>();
        String line;
        //noinspection NestedAssignment
        while ((line = input.readLine()) != null) {
            var command = command(line);
            var argument = argument(line);
            switch (command) {
                case TRACE -> PickerTrace.set(true, PickerMain::log);
                case TITLE -> title = argument;
                case HINT -> hint = argument;
                case ITEM -> items.add(item(argument));
                case SHOW -> {
                    return new PickerModel(title, hint, items, index(argument).orElse(0));
                }
                default -> {
                    // Unknown lines are skipped, so either side can be newer.
                }
            }
        }
        return null;
    }

    /** A row's icon, as the window receives it. */
    record Icon(int row, ArgbImage image) {
    }

    /** The line that gives row {@code row} its icon. */
    public static String icon(int row, ArgbImage image) {
        return ICON + ' ' + row + ' ' + Base64.getEncoder().encodeToString(PngEncoder.encode(image));
    }

    /** The icon an {@code icon} line's argument carries; null when it carries none that can be read. */
    @Nullable
    static Icon icon(String argument) {
        var space = argument.indexOf(' ');
        var row = index(space < 0 ? "" : argument.substring(0, space));
        if (row.isEmpty()) {
            return null;
        }
        try {
            return new Icon(row.getAsInt(), PngDecoder.decode(Base64.getDecoder().decode(argument.substring(space + 1).trim())));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static PickerModel.Item item(String argument) {
        var marked = argument.startsWith("m");
        var rest = argument.length() > 2 ? argument.substring(2) : "";
        var tab = rest.indexOf('\t');
        return tab < 0 ? new PickerModel.Item(rest, "", marked) : new PickerModel.Item(rest.substring(0, tab), rest.substring(tab + 1), marked);
    }

    static String command(String line) {
        var space = line.indexOf(' ');
        return space < 0 ? line : line.substring(0, space);
    }

    static String argument(String line) {
        var space = line.indexOf(' ');
        return space < 0 ? "" : line.substring(space + 1);
    }

    /** A row number, empty when {@code text} is none. */
    public static OptionalInt index(String text) {
        try {
            return OptionalInt.of(Integer.parseInt(text.trim()));
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    /** {@code text} on one line without tabs, so it cannot end a message or a field early. */
    static String clean(@Nullable String text) {
        return text == null ? "" : text.replaceAll("[\\t\\r\\n]+", " ").strip();
    }
}
