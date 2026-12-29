package com.getpcpanel.util.version;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;

import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.util.version.AutoUpdateService.UpdateException;
import com.sun.nio.file.ExtendedOpenOption;

/**
 * A downloaded installer, held open so that on Windows no program can write, replace, rename or delete it, nor rename its
 * folder, until this is closed. The file that was checked is therefore the file that runs; starting it stays possible, as
 * that only reads.
 */
final class InstallerFile implements Closeable {
    private static final Set<OpenOption> OPTIONS = SystemUtils.IS_OS_WINDOWS
            ? Set.of(StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_WRITE, ExtendedOpenOption.NOSHARE_DELETE)
            : Set.of(StandardOpenOption.READ);

    private final Path path;
    private final FileChannel channel;

    private InstallerFile(Path path, FileChannel channel) {
        this.path = path;
        this.channel = channel;
    }

    static InstallerFile open(Path path) throws IOException {
        return new InstallerFile(path, FileChannel.open(path, OPTIONS));
    }

    Path path() {
        return path;
    }

    /** Checks the size and SHA-256 of the file on disk, read through the handle that keeps others from changing it. */
    void require(UpdateManifest.Installer expected) throws IOException {
        if (channel.size() != expected.size() || !sha256().equalsIgnoreCase(expected.sha256())) {
            throw new UpdateException("The downloaded installer is damaged or was changed, so it was not installed.");
        }
    }

    private String sha256() throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            var buffer = ByteBuffer.allocate(1 << 16);
            channel.position(0);
            while (channel.read(buffer) >= 0) {
                digest.update(buffer.flip());
                buffer.clear();
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform has SHA-256", e);
        }
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
