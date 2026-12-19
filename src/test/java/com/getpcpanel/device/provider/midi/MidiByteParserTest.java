package com.getpcpanel.device.provider.midi;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiListener;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;

class MidiByteParserTest {
    private final List<Object> received = new ArrayList<>();
    private MidiByteParser parser;

    @BeforeEach
    void setUp() {
        received.clear();
        parser = new MidiByteParser(new MidiListener() {
            @Override
            public void onShort(MidiMessage message) {
                received.add(message);
            }

            @Override
            public void onSysex(byte[] data) {
                received.add(data);
            }
        });
    }

    private void feed(int... bytes) {
        var data = new byte[bytes.length];
        for (var i = 0; i < bytes.length; i++) {
            data[i] = (byte) bytes[i];
        }
        parser.feed(data, 0, data.length);
    }

    private static byte[] bytes(int... values) {
        var data = new byte[values.length];
        for (var i = 0; i < values.length; i++) {
            data[i] = (byte) values[i];
        }
        return data;
    }

    @Test
    void channelMessage() {
        feed(0xB0, 0x07, 0x7F);

        assertEquals(List.of(new MidiMessage(0xB0, 7, 127)), received);
    }

    @Test
    void runningStatus() {
        feed(0x90, 0x3C, 0x7F, 0x3E, 0x00);

        assertEquals(List.of(new MidiMessage(0x90, 0x3C, 0x7F), new MidiMessage(0x90, 0x3E, 0)), received);
    }

    @Test
    void twoByteMessage() {
        feed(0xC5, 0x10);

        assertEquals(List.of(new MidiMessage(0xC5, 16, 0)), received);
    }

    @Test
    void sysexAcrossFeeds() {
        feed(0xF0, 0x00, 0x00, 0x66);
        feed(0x14, 0x12, 0x00, 0x41, 0xF7);

        assertEquals(1, received.size());
        assertArrayEquals(bytes(0xF0, 0x00, 0x00, 0x66, 0x14, 0x12, 0x00, 0x41, 0xF7), (byte[]) received.getFirst());
    }

    @Test
    void realtimeInsideSysex() {
        feed(0xF0, 0x01, 0xF8, 0x02, 0xF7);

        assertEquals(2, received.size());
        assertEquals(new MidiMessage(0xF8, 0, 0), received.get(0));
        assertArrayEquals(bytes(0xF0, 0x01, 0x02, 0xF7), (byte[]) received.get(1));
    }

    @Test
    void realtimeKeepsRunningStatus() {
        feed(0x90, 0x3C, 0xF8, 0x7F, 0x3E, 0x01);

        assertEquals(List.of(new MidiMessage(0xF8, 0, 0), new MidiMessage(0x90, 0x3C, 0x7F), new MidiMessage(0x90, 0x3E, 1)), received);
    }

    @Test
    void statusAbortsSysex() {
        feed(0xF0, 0x01, 0xB0, 0x07, 0x10);

        assertEquals(List.of(new MidiMessage(0xB0, 7, 16)), received);
    }

    @Test
    void oversizeSysexDropped() {
        var data = new byte[70_002];
        data[0] = (byte) 0xF0;
        for (var i = 1; i < data.length - 1; i++) {
            data[i] = 0x01;
        }
        data[data.length - 1] = (byte) 0xF7;
        parser.feed(data, 0, data.length);
        feed(0xB0, 0x01, 0x02);

        assertEquals(List.of(new MidiMessage(0xB0, 1, 2)), received);
    }

    @Test
    void strayDataBytesIgnored() {
        feed(0x01, 0x02, 0xB0, 0x07, 0x10);

        assertEquals(List.of(new MidiMessage(0xB0, 7, 16)), received);
    }

    @Test
    void systemCommonClearsRunningStatus() {
        feed(0x90, 0x3C, 0x7F, 0xF3, 0x05, 0x3E, 0x01);

        assertEquals(List.of(new MidiMessage(0x90, 0x3C, 0x7F), new MidiMessage(0xF3, 5, 0)), received);
    }

    @Test
    void feedHonorsOffsetAndLength() {
        var data = bytes(0x00, 0xB0, 0x07, 0x10, 0x00);
        parser.feed(data, 1, 3);

        assertEquals(List.of(new MidiMessage(0xB0, 7, 16)), received);
    }

    @Test
    void encodeRoundTrips() {
        assertArrayEquals(bytes(0x90, 60, 100), MidiByteParser.encode(new MidiMessage(0x90, 60, 100)));
        assertEquals(2, MidiByteParser.encode(new MidiMessage(0xC0, 5, 0)).length);
        assertEquals(2, MidiByteParser.encode(new MidiMessage(0xD3, 5, 0)).length);
        assertEquals(1, MidiByteParser.encode(new MidiMessage(0xF8, 0, 0)).length);
        assertEquals(3, MidiByteParser.encode(new MidiMessage(0xF2, 1, 2)).length);
        assertEquals(2, MidiByteParser.encode(new MidiMessage(0xF3, 1, 0)).length);
    }
}
