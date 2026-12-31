package dev.niels.discord.impl;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import javax.annotation.Nullable;

import lombok.RequiredArgsConstructor;

/**
 * Windows transport over the Discord named pipe ({@code \\.\pipe\discord-ipc-N}).
 *
 * <p>Reading and writing go on at the same time ({@link WindowsPipe}), which {@code RandomAccessFile} can't: on its
 * <em>synchronous</em> handle Windows lets a write wait for the read under way. On a quiet connection that is a deadlock:
 * the write waits for the handle, the read for a frame, and Discord for the write.
 */
@RequiredArgsConstructor
final class WindowsPipeConnection implements DiscordIpcConnection {
    private static final String NAME = "\\\\.\\pipe\\discord-ipc-";

    private final WindowsPipe pipe;

    @Nullable
    static WindowsPipeConnection openFirstAvailable() {
        return openFirstAvailable(NAME);
    }

    @Nullable
    static WindowsPipeConnection openFirstAvailable(String name) {
        for (var i = 0; i < 10; i++) {
            try {
                return new WindowsPipeConnection(WindowsPipe.open(name + i));
            } catch (IOException ignored) {
                // No Discord of this user at this index: try the next one.
            }
        }
        return null;
    }

    @Override
    public void writeFrame(int opcode, byte[] payload) throws IOException {
        pipe.write(DiscordIpcFraming.encode(opcode, payload));
    }

    @Override
    public Frame readFrame() throws IOException {
        var head = ByteBuffer.wrap(pipe.read(8)).order(ByteOrder.LITTLE_ENDIAN);
        return new Frame(head.getInt(0), pipe.read(DiscordIpcFraming.checkLength(head.getInt(4))));
    }

    @Override
    public boolean isOpen() {
        return pipe.isOpen();
    }

    @Override
    public void close() {
        pipe.close();
    }
}
