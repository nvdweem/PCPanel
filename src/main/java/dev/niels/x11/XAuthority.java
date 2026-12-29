package dev.niels.x11;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The keys to a user's X servers, as the file {@code $XAUTHORITY} (else {@code ~/.Xauthority}) holds them. */
final class XAuthority {
    static final String COOKIE = "MIT-MAGIC-COOKIE-1";

    private XAuthority() {
    }

    static Path file(String configured, String home) {
        return configured == null || configured.isBlank() ? Path.of(home, ".Xauthority") : Path.of(configured);
    }

    /** The cookies that may open display {@code number}; empty when the file is missing or damaged. */
    static List<byte[]> cookies(Path file, int number) {
        try {
            return cookies(Files.readAllBytes(file), number);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    static List<byte[]> cookies(byte[] content, int number) {
        var found = new ArrayList<byte[]>();
        var in = ByteBuffer.wrap(content); // big-endian, whatever the machine is
        try {
            while (in.hasRemaining()) {
                in.getShort(); // the address family
                field(in); // the address
                var display = text(field(in));
                var name = text(field(in));
                var data = field(in);
                if (COOKIE.equals(name) && (display.isEmpty() || display.equals(String.valueOf(number)))) {
                    found.add(data);
                }
            }
        } catch (BufferUnderflowException e) {
            // cut off: what came before counts
        }
        return found;
    }

    private static byte[] field(ByteBuffer in) {
        var bytes = new byte[in.getShort() & 0xFFFF];
        in.get(bytes);
        return bytes;
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }
}
