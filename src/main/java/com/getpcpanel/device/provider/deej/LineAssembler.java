package com.getpcpanel.device.provider.deej;

import java.util.function.Consumer;

/**
 * Splits a serial byte stream into lines on {@code '\n'}, dropping {@code '\r'}. A line longer than {@link #MAX_LINE}
 * (a port that isn't the expected device, a wrong baud rate) is discarded up to its end.
 */
final class LineAssembler {
    static final int MAX_LINE = 4096;

    private final Consumer<String> onLine;
    private final StringBuilder line = new StringBuilder();
    private boolean overlong;

    LineAssembler(Consumer<String> onLine) {
        this.onLine = onLine;
    }

    void accept(byte[] data, int length) {
        for (var i = 0; i < length; i++) {
            var c = (char) (data[i] & 0xFF);
            if (c == '\n') {
                var complete = overlong ? null : line.toString();
                line.setLength(0);
                overlong = false;
                if (complete != null) {
                    onLine.accept(complete);
                }
            } else if (c != '\r' && !overlong) {
                if (line.length() < MAX_LINE) {
                    line.append(c);
                } else {
                    overlong = true;
                    line.setLength(0);
                }
            }
        }
    }
}
