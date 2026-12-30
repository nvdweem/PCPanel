package com.getpcpanel.util.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import lombok.experimental.UtilityClass;

/** Writes files that must survive a crash or a full disk halfway through. */
@UtilityClass
public class SafeFiles {
    private static final int MOVE_ATTEMPTS = 5;
    private static final long MOVE_RETRY_MS = 50;

    /**
     * Replaces the contents of {@code file} in one step: the complete text goes to disk beside it first, so there is
     * always a whole file, the previous one or the new one. A symbolic link stays, and the file it points at is replaced.
     */
    public static void replace(Path file, String text, Charset charset) throws IOException {
        var target = Files.exists(file) ? file.toRealPath() : file.toAbsolutePath();
        Files.createDirectories(target.getParent());
        var next = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            try (var out = FileChannel.open(next, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                var bytes = ByteBuffer.wrap(text.getBytes(charset));
                while (bytes.hasRemaining()) {
                    out.write(bytes);
                }
                out.force(true);
            }
            if (Files.exists(target) && Files.getFileStore(target).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(next, Files.getPosixFilePermissions(target));
            }
            move(next, target);
        } finally {
            Files.deleteIfExists(next);
        }
    }

    /** Windows refuses to replace a file that another program, such as a virus scanner, has open for a moment. */
    private static void move(Path next, Path target) throws IOException {
        for (var attempt = 1; ; attempt++) {
            try {
                Files.move(next, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(next, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AccessDeniedException e) {
                if (attempt == MOVE_ATTEMPTS) {
                    throw e;
                }
                try {
                    Thread.sleep(MOVE_RETRY_MS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }
}
