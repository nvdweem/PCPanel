package com.getpcpanel.report;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

/**
 * Shortens the serials of the known devices to their last four characters, which still tell devices apart, so the same
 * device reads the same in the public issue and in every file of the bundle. A serial in an address is matched in its
 * encoded form too.
 */
final class SerialMask {
    private static final int SHOWN = 4;
    /** What to find and what to put there, the longest first so no serial is cut up by a shorter one inside it. */
    private final Map<String, String> replacements = new LinkedHashMap<>();

    SerialMask(Collection<String> serials) {
        serials.stream()
               .filter(serial -> serial != null && serial.length() > SHOWN)
               .sorted(Comparator.comparingInt(String::length).reversed())
               .forEach(serial -> {
                   replacements.put(bytes(serial), bytes(of(serial)));
                   replacements.put(encoded(serial), encoded(of(serial)));
               });
    }

    static String of(String serial) {
        return serial.length() <= SHOWN ? serial : "*" + serial.substring(serial.length() - SHOWN);
    }

    /** {@code content} with every known serial shortened; all other bytes stay as they are, whatever their encoding. */
    byte[] apply(byte[] content) {
        var text = new String(content, StandardCharsets.ISO_8859_1);
        for (var replacement : replacements.entrySet()) {
            text = StringUtils.replace(text, replacement.getKey(), replacement.getValue());
        }
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** The UTF-8 bytes of {@code text}, one per character, as {@link #apply} reads a file. */
    private static String bytes(String text) {
        return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
    }

    private static String encoded(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20").replace("%2A", "*");
    }
}
