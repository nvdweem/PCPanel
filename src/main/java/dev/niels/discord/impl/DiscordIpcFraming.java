package dev.niels.discord.impl;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Encodes a Discord IPC frame: uint32 opcode + uint32 length (both little-endian) + body, as one buffer. */
final class DiscordIpcFraming {
    /** Far above any RPC answer; a frame's header never decides how much memory is taken beyond this. */
    static final int MAX_FRAME_LENGTH = 16 * 1024 * 1024;

    private DiscordIpcFraming() {
    }

    static int checkLength(int length) throws IOException {
        if (length < 0 || length > MAX_FRAME_LENGTH) {
            throw new IOException("Invalid Discord frame length " + length);
        }
        return length;
    }

    static byte[] encode(int opcode, byte[] body) {
        return ByteBuffer.allocate(8 + body.length).order(ByteOrder.LITTLE_ENDIAN)
                         .putInt(opcode).putInt(body.length).put(body).array();
    }
}
