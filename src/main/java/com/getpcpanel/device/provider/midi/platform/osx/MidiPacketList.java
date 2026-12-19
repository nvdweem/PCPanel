package com.getpcpanel.device.provider.midi.platform.osx;

import java.util.function.Consumer;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;

/**
 * Reads and writes CoreMIDI's {@code MIDIPacketList} as raw memory, packed to 4 bytes as CoreMIDI declares it:
 * {@code numPackets} (UInt32) at 0, then packets of {@code timeStamp} (UInt64), {@code length} (UInt16) and the data.
 * The next packet starts right after the data on x86_64 and at the next 4-byte boundary on arm64
 * ({@code MIDIPacketNext}).
 */
final class MidiPacketList {
    static final int LIST_HEADER = 4;
    static final int PACKET_HEADER = 10;
    /** The data sent per packet list; CoreMIDI takes packet lists up to 65 536 bytes, header included. */
    static final int MAX_PACKET_DATA = 4096;

    private MidiPacketList() {
    }

    /** A list holding {@code data} as one packet, sent at once (timestamp 0). */
    static Memory of(byte[] data, int offset, int length) {
        var list = new Memory(LIST_HEADER + PACKET_HEADER + Math.max(length, 1));
        list.clear();
        list.setInt(0, 1);
        list.setLong(LIST_HEADER, 0);
        list.setShort(LIST_HEADER + 8, (short) length);
        list.write(LIST_HEADER + PACKET_HEADER, data, offset, length);
        return list;
    }

    /** Hands each packet's data to {@code consumer}; {@code arm64} selects the packet alignment. */
    static void forEachPacket(Pointer list, Consumer<byte[]> consumer, boolean arm64) {
        var count = list.getInt(0);
        long offset = LIST_HEADER;
        for (var i = 0; i < count; i++) {
            var length = list.getShort(offset + 8) & 0xFFFF;
            consumer.accept(list.getByteArray(offset + PACKET_HEADER, length));
            offset += PACKET_HEADER + length;
            if (arm64) {
                offset = (offset + 3) & ~3L;
            }
        }
    }
}
