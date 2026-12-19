package com.getpcpanel.device.provider.midi.platform.osx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;

import org.junit.jupiter.api.Test;

import com.sun.jna.Memory;

class MidiPacketListTest {
    @Test
    void singlePacketRoundTrips() {
        var data = new byte[] { (byte) 0xB0, 7, 100 };
        var list = MidiPacketList.of(data, 0, data.length);
        var packets = new ArrayList<byte[]>();

        MidiPacketList.forEachPacket(list, packets::add, false);

        assertEquals(1, packets.size());
        assertArrayEquals(data, packets.getFirst());
    }

    @Test
    void layoutIsPackedToFourBytes() {
        var list = MidiPacketList.of(new byte[] { 1, 2 }, 0, 2);

        assertEquals(1, list.getInt(0));
        assertEquals(0, list.getLong(4));
        assertEquals(2, list.getShort(12));
        assertEquals(1, list.getByte(14));
    }

    @Test
    void nextPacketIsAlignedOnArm64Only() {
        // Two packets of 3 bytes: the second starts at 4+10+3=17 on x86_64 and at 20 on arm64.
        for (var arm : new boolean[] { false, true }) {
            var second = arm ? 20 : 17;
            var list = new Memory(second + 13);
            list.clear();
            list.setInt(0, 2);
            list.setShort(12, (short) 3);
            list.write(14, new byte[] { (byte) 0x90, 60, 1 }, 0, 3);
            list.setShort(second + 8, (short) 3);
            list.write(second + 10, new byte[] { (byte) 0x80, 60, 0 }, 0, 3);
            var packets = new ArrayList<byte[]>();

            MidiPacketList.forEachPacket(list, packets::add, arm);

            assertEquals(2, packets.size());
            assertArrayEquals(new byte[] { (byte) 0x80, 60, 0 }, packets.get(1));
        }
    }
}
